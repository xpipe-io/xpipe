package io.xpipe.app.rdp;

import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.COM.COMUtils;
import com.sun.jna.platform.win32.COM.Unknown;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.OleAuto;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.ptr.PointerByReference;

// For interfaces that are not reachable through IDispatch, so their methods have to be called by vtable slot
final class RdpActiveXComObject extends Unknown implements AutoCloseable {

    RdpActiveXComObject(Pointer p) {
        super(p);
    }

    @Override
    public void close() {
        Release();
    }

    static RdpActiveXComObject query(Pointer object, String iid) {
        var ref = new PointerByReference();
        COMUtils.checkRC(new Unknown(object).QueryInterface(new Guid.REFIID(new Guid.IID(iid)), ref));
        return new RdpActiveXComObject(ref.getValue());
    }

    int invoke(int slot, Object... args) {
        var all = new Object[1 + args.length];
        all[0] = getPointer();
        System.arraycopy(args, 0, all, 1, args.length);
        return _invokeNativeInt(slot, all);
    }

    void invokeChecked(int slot, Object... args) {
        COMUtils.checkRC(new WinNT.HRESULT(invoke(slot, args)));
    }

    void invokeWithBstr(int slot, String value, Object... rest) {
        var bstr = OleAuto.INSTANCE.SysAllocString(value);
        try {
            var args = new Object[1 + rest.length];
            args[0] = bstr;
            System.arraycopy(rest, 0, args, 1, rest.length);
            invokeChecked(slot, args);
        } finally {
            OleAuto.INSTANCE.SysFreeString(bstr);
        }
    }
}
