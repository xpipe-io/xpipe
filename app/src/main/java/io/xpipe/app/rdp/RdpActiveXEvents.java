package io.xpipe.app.rdp;

import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.COM.COMUtils;
import com.sun.jna.platform.win32.COM.DispatchListener;
import com.sun.jna.platform.win32.COM.IDispatch;
import com.sun.jna.platform.win32.COM.IDispatchCallback;
import com.sun.jna.platform.win32.COM.IUnknown;
import com.sun.jna.platform.win32.COM.TypeInfo;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.OaIdl;
import com.sun.jna.platform.win32.OleAuto;
import com.sun.jna.platform.win32.Variant;
import com.sun.jna.platform.win32.WTypes;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinError;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

final class RdpActiveXEvents implements IDispatchCallback {

    interface Listener {

        void onLoginComplete();

        void onDisconnected(int reason);

        void onRemoteProgramResult(String program, int result);

        void onRemoteDesktopSizeChange(int width, int height);

        void onEnterFullScreen();

        void onLeaveFullScreen();

        void onRequestContainerMinimize();
    }

    // Also keeps the callbacks reachable for as long as the control may call them
    private final DispatchListener sink = new DispatchListener(this);
    private final Guid.IID eventInterface;
    private final int loginCompleteId;
    private final int disconnectedId;
    private final int remoteProgramResultId;
    private final int remoteDesktopSizeChangeId;
    private final int enterFullScreenId;
    private final int leaveFullScreenId;
    private final int requestContainerMinimizeId;
    private final Listener listener;
    private RdpActiveXComObject connectionPoint;
    private int cookie;

    private RdpActiveXEvents(TypeInfo typeInfo, Listener listener) {
        var attrRef = new PointerByReference();
        COMUtils.checkRC(typeInfo.GetTypeAttr(attrRef));
        var attr = new OaIdl.TYPEATTR(attrRef.getValue());
        this.eventInterface = new Guid.IID(attr.guid.toGuidString());
        typeInfo.ReleaseTypeAttr(attr);

        this.loginCompleteId = getMemberId(typeInfo, "OnLoginComplete");
        this.disconnectedId = getMemberId(typeInfo, "OnDisconnected");
        this.remoteProgramResultId = getMemberId(typeInfo, "OnRemoteProgramResult");
        this.remoteDesktopSizeChangeId = getMemberId(typeInfo, "OnRemoteDesktopSizeChange");
        this.enterFullScreenId = getMemberId(typeInfo, "OnEnterFullScreenMode");
        this.leaveFullScreenId = getMemberId(typeInfo, "OnLeaveFullScreenMode");
        this.requestContainerMinimizeId = getMemberId(typeInfo, "OnRequestContainerMinimize");
        this.listener = listener;
    }

    static RdpActiveXEvents advise(Pointer control, Listener listener) {
        RdpActiveXEvents events;
        var typeInfo = findEventTypeInfo(control);
        try {
            events = new RdpActiveXEvents(typeInfo, listener);
        } finally {
            typeInfo.Release();
        }

        // IConnectionPointContainer::FindConnectionPoint
        var container = RdpActiveXComObject.query(control, "{B196B284-BAB4-101A-B69C-00AA00341D07}");
        var pointRef = new PointerByReference();
        try {
            container.invokeChecked(4, events.eventInterface, pointRef);
        } finally {
            container.Release();
        }

        var point = new RdpActiveXComObject(pointRef.getValue());
        var cookieRef = new IntByReference();
        try {
            // IConnectionPoint::Advise
            point.invokeChecked(5, events.getPointer(), cookieRef);
        } catch (RuntimeException e) {
            point.Release();
            throw e;
        }
        events.connectionPoint = point;
        events.cookie = cookieRef.getValue();
        return events;
    }

    void unadvise() {
        try {
            // IConnectionPoint::Unadvise
            connectionPoint.invokeChecked(6, cookie);
        } finally {
            connectionPoint.Release();
        }
    }

    private static int getMemberId(TypeInfo typeInfo, String name) {
        var ids = new OaIdl.MEMBERID[1];
        COMUtils.checkRC(
                typeInfo.GetIDsOfNames(new WTypes.LPOLESTR[] {new WTypes.LPOLESTR(name)}, new WinDef.UINT(1), ids));
        return ids[0].intValue();
    }

    private static TypeInfo findEventTypeInfo(Pointer control) {
        // IProvideClassInfo::GetClassInfo
        var provider = RdpActiveXComObject.query(control, "{B196B283-BAB4-101A-B69C-00AA00341D07}");
        var classInfoRef = new PointerByReference();
        try {
            provider.invokeChecked(3, classInfoRef);
        } finally {
            provider.Release();
        }

        var classInfo = new TypeInfo(classInfoRef.getValue());
        try {
            var flags = new IntByReference();
            for (int i = 0; COMUtils.SUCCEEDED(classInfo.GetImplTypeFlags(new WinDef.UINT(i), flags)); i++) {
                // IMPLTYPEFLAG_FDEFAULT | IMPLTYPEFLAG_FSOURCE
                if ((flags.getValue() & 3) != 3) {
                    continue;
                }

                var refType = new OaIdl.HREFTYPEByReference();
                COMUtils.checkRC(classInfo.GetRefTypeOfImplType(new WinDef.UINT(i), refType));
                var typeInfoRef = new PointerByReference();
                COMUtils.checkRC(classInfo.GetRefTypeInfo(refType.getValue(), typeInfoRef));
                return new TypeInfo(typeInfoRef.getValue());
            }
        } finally {
            classInfo.Release();
        }

        throw new IllegalStateException("The RDP ActiveX control has no default event interface");
    }

    @Override
    public Pointer getPointer() {
        return sink.getPointer();
    }

    @Override
    public WinNT.HRESULT QueryInterface(Guid.REFIID riid, PointerByReference ppvObject) {
        var iid = riid.getValue();
        if (!iid.equals(eventInterface)
                && !iid.equals(IUnknown.IID_IUNKNOWN)
                && !iid.equals(IDispatch.IID_IDISPATCH)) {
            ppvObject.setValue(null);
            return new WinNT.HRESULT(WinError.E_NOINTERFACE);
        }

        ppvObject.setValue(getPointer());
        return WinError.S_OK;
    }

    // The sink is not reference counted, it lives as long as this object
    @Override
    public int AddRef() {
        return 2;
    }

    @Override
    public int Release() {
        return 1;
    }

    @Override
    public WinNT.HRESULT GetTypeInfoCount(WinDef.UINTByReference pctinfo) {
        return new WinNT.HRESULT(WinError.E_NOTIMPL);
    }

    @Override
    public WinNT.HRESULT GetTypeInfo(WinDef.UINT iTInfo, WinDef.LCID lcid, PointerByReference ppTInfo) {
        return new WinNT.HRESULT(WinError.E_NOTIMPL);
    }

    @Override
    public WinNT.HRESULT GetIDsOfNames(
            Guid.REFIID riid, WString[] rgszNames, int cNames, WinDef.LCID lcid, OaIdl.DISPIDByReference rgDispId) {
        return new WinNT.HRESULT(WinError.E_NOTIMPL);
    }

    @Override
    public WinNT.HRESULT Invoke(
            OaIdl.DISPID dispIdMember,
            Guid.REFIID riid,
            WinDef.LCID lcid,
            WinDef.WORD wFlags,
            OleAuto.DISPPARAMS.ByReference pDispParams,
            Variant.VARIANT.ByReference pVarResult,
            OaIdl.EXCEPINFO.ByReference pExcepInfo,
            IntByReference puArgErr) {
        var id = dispIdMember.intValue();
        // The arguments are in reverse order
        var args = pDispParams.getArgs();
        if (id == loginCompleteId) {
            listener.onLoginComplete();
        } else if (id == disconnectedId && args.length >= 1) {
            listener.onDisconnected(args[args.length - 1].intValue());
        } else if (id == remoteProgramResultId && args.length >= 2) {
            listener.onRemoteProgramResult(args[args.length - 1].stringValue(), args[args.length - 2].intValue());
        } else if (id == remoteDesktopSizeChangeId && args.length >= 2) {
            listener.onRemoteDesktopSizeChange(args[args.length - 1].intValue(), args[args.length - 2].intValue());
        } else if (id == enterFullScreenId) {
            listener.onEnterFullScreen();
        } else if (id == leaveFullScreenId) {
            listener.onLeaveFullScreen();
        } else if (id == requestContainerMinimizeId) {
            listener.onRequestContainerMinimize();
        }
        return WinError.S_OK;
    }
}
