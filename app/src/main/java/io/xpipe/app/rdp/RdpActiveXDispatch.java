package io.xpipe.app.rdp;

import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.COM.COMUtils;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.OaIdl;
import com.sun.jna.platform.win32.COM.COMLateBindingObject;
import com.sun.jna.platform.win32.COM.Dispatch;
import com.sun.jna.platform.win32.COM.IDispatch;
import com.sun.jna.platform.win32.OleAuto;
import com.sun.jna.platform.win32.Variant;

final class RdpActiveXDispatch extends COMLateBindingObject implements AutoCloseable {

    RdpActiveXDispatch(IDispatch dispatch) {
        super(dispatch);
    }

    Pointer getDispatchPointer() {
        return ((Dispatch) getIDispatch()).getPointer();
    }

    RdpActiveXDispatch newestChild(String name, int newest, int oldest) {
        // Each version exposes a superset of the previous one, so use the newest available
        for (int i = newest; i >= oldest; i--) {
            var versioned = i == 1 ? name : name + i;
            if (hasMember(versioned)) {
                return new RdpActiveXDispatch(getAutomationProperty(versioned));
            }
        }
        throw new IllegalStateException("The RDP ActiveX control has no " + name);
    }

    private boolean hasMember(String name) {
        var hr = getIDispatch()
                .GetIDsOfNames(
                        new Guid.REFIID(Guid.IID_NULL),
                        new WString[] {new WString(name)},
                        1,
                        LOCALE_USER_DEFAULT,
                        new OaIdl.DISPIDByReference());
        return COMUtils.SUCCEEDED(hr);
    }

    void put(String name, String value) {
        setProperty(name, value);
    }

    void put(String name, int value) {
        setProperty(name, value);
    }

    void put(String name, boolean value) {
        setProperty(name, value);
    }

    int getInt(String name) {
        return getIntProperty(name);
    }

    void call(String name, Variant.VARIANT... args) {
        try {
            invokeNoReply(name, args);
        } finally {
            clear(args);
        }
    }

    String callForString(String name, Variant.VARIANT... args) {
        try {
            var result = invoke(name, args);
            try {
                return result.stringValue();
            } finally {
                OleAuto.INSTANCE.VariantClear(result);
            }
        } finally {
            clear(args);
        }
    }

    private static void clear(Variant.VARIANT... args) {
        for (var arg : args) {
            OleAuto.INSTANCE.VariantClear(arg);
        }
    }

    @Override
    public void close() {
        getIDispatch().Release();
    }
}
