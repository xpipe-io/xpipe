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

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

final class RdpActiveXEvents implements IDispatchCallback {

    interface Listener {

        void onLoginComplete();

        void onDisconnected(int reason);

        void onRemoteProgramResult(String program, int result);

        void onRemoteDesktopSizeChange(int width, int height);

        void onEnterFullScreen();

        void onLeaveFullScreen();

        // Only requested in container handled full screen
        void onRequestGoFullScreen();

        void onRequestLeaveFullScreen();

        void onRequestContainerMinimize();
    }

    // Also keeps the callbacks reachable for as long as the control may call them
    private final DispatchListener sink = new DispatchListener(this);
    private final Guid.IID eventInterface;
    private final Map<Integer, Consumer<List<Variant.VARIANT>>> handlers = new HashMap<>();
    private RdpActiveXComObject connectionPoint;
    private int cookie;

    private RdpActiveXEvents(TypeInfo typeInfo, Listener listener) {
        var attrRef = new PointerByReference();
        COMUtils.checkRC(typeInfo.GetTypeAttr(attrRef));
        var attr = new OaIdl.TYPEATTR(attrRef.getValue());
        this.eventInterface = new Guid.IID(attr.guid.toGuidString());
        typeInfo.ReleaseTypeAttr(attr);

        on(typeInfo, "OnLoginComplete", 0, args -> listener.onLoginComplete());
        on(typeInfo, "OnDisconnected", 1, args -> listener.onDisconnected(args.get(0).intValue()));
        on(typeInfo, "OnRemoteProgramResult", 2, args -> listener.onRemoteProgramResult(
                args.get(0).stringValue(), args.get(1).intValue()));
        on(typeInfo, "OnRemoteDesktopSizeChange", 2, args -> listener.onRemoteDesktopSizeChange(
                args.get(0).intValue(), args.get(1).intValue()));
        on(typeInfo, "OnEnterFullScreenMode", 0, args -> listener.onEnterFullScreen());
        on(typeInfo, "OnLeaveFullScreenMode", 0, args -> listener.onLeaveFullScreen());
        on(typeInfo, "OnRequestGoFullScreen", 0, args -> listener.onRequestGoFullScreen());
        on(typeInfo, "OnRequestLeaveFullScreen", 0, args -> listener.onRequestLeaveFullScreen());
        on(typeInfo, "OnRequestContainerMinimize", 0, args -> listener.onRequestContainerMinimize());
    }

    private void on(TypeInfo typeInfo, String name, int argCount, Consumer<List<Variant.VARIANT>> handler) {
        var ids = new OaIdl.MEMBERID[1];
        COMUtils.checkRC(
                typeInfo.GetIDsOfNames(new WTypes.LPOLESTR[] {new WTypes.LPOLESTR(name)}, new WinDef.UINT(1), ids));
        handlers.put(ids[0].intValue(), args -> {
            if (args.size() >= argCount) {
                handler.accept(args);
            }
        });
    }

    static RdpActiveXEvents advise(Pointer control, Listener listener) {
        RdpActiveXEvents events;
        var typeInfo = findEventTypeInfo(control);
        try {
            events = new RdpActiveXEvents(typeInfo, listener);
        } finally {
            typeInfo.Release();
        }

        var pointRef = new PointerByReference();
        try (var container = RdpActiveXComObject.query(control, "{B196B284-BAB4-101A-B69C-00AA00341D07}")) {
            // IConnectionPointContainer::FindConnectionPoint
            container.invokeChecked(4, events.eventInterface, pointRef);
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
        try (var point = connectionPoint) {
            // IConnectionPoint::Unadvise
            point.invokeChecked(6, cookie);
        }
    }

    private static TypeInfo findEventTypeInfo(Pointer control) {
        var classInfoRef = new PointerByReference();
        try (var provider = RdpActiveXComObject.query(control, "{B196B283-BAB4-101A-B69C-00AA00341D07}")) {
            // IProvideClassInfo::GetClassInfo
            provider.invokeChecked(3, classInfoRef);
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
        var handler = handlers.get(dispIdMember.intValue());
        if (handler != null) {
            // The arguments are passed in reverse order. The array is the one of the caller, so it is not reordered
            // in place
            var args = Arrays.asList(pDispParams.getArgs().clone());
            Collections.reverse(args);
            handler.accept(args);
        }
        return WinError.S_OK;
    }
}
