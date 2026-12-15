package io.xpipe.app.rdp;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;

import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.*;
import com.sun.jna.platform.win32.COM.Dispatch;
import com.sun.jna.platform.win32.COM.IDispatch;
import com.sun.jna.ptr.PointerByReference;

import java.nio.file.Path;
import java.util.List;

final class RdpActiveXControl {

    static RdpActiveXControl create(Path library) {
        // Resolve the dependencies of the library from its own directory
        if (Kernel32.INSTANCE.LoadLibraryEx(library.toString(), null, 0x8) == null) {
            throw new IllegalStateException("Unable to load " + library + ": " + Kernel32.INSTANCE.GetLastError());
        }
        var getClassObject = NativeLibrary.getInstance(library.toString()).getFunction("DllGetClassObject");

        var iidClassFactory = new Guid.IID("{00000001-0000-0000-C000-000000000046}");
        // MsTscAx.MsTscAx.13 down to MsTscAx.MsTscAx.1, which are the same in mstscax.dll and rdclientax.dll. Not
        // every version can be created, e.g. rdclientax.dll has no version 13
        for (var clsidString : List.of(
                "{3F859AA3-C2D4-4FAA-B0E4-FD0C9C4E5E3A}",
                "{1DF7C823-B2D4-4B54-975A-F2AC5D7CF8B8}",
                "{A0C63C30-F08D-4AB4-907C-34905D770C7D}",
                "{8B918B82-7985-4C24-89DF-C33AD2BBFBCD}",
                "{A3BC03A0-041D-42E3-AD22-882B7865C9C5}",
                "{54D38BF7-B1EF-4479-9674-1BD6EA465258}",
                "{D2EA46A7-C2BF-426B-AF24-E19C44456399}",
                "{4EB2F086-C818-447E-B32C-C51CE2B30D31}",
                "{6AE29350-321B-42BE-BBE5-12FB5270C0DE}",
                "{ACE575FD-1FCF-4074-9401-EBAB990FA9DE}",
                "{3523C2FB-4031-44E4-9A3B-F1E94986EE7F}",
                "{7CACBD7B-0D99-468F-AC33-22E495C0AFE5}",
                "{A41A4187-5A86-4E26-B40A-856F9035D9CB}")) {
            var clsid = new Guid.CLSID(clsidString);
            var factoryRef = new PointerByReference();
            if (getClassObject.invokeInt(new Object[] {clsid, iidClassFactory, factoryRef}) != 0
                    || factoryRef.getValue() == null) {
                continue;
            }

            var factory = new RdpActiveXComObject(factoryRef.getValue());
            var controlRef = new PointerByReference();
            try {
                // IClassFactory::CreateInstance
                if (factory.invoke(3, null, IDispatch.IID_IDISPATCH, controlRef) != 0 || controlRef.getValue() == null) {
                    continue;
                }
            } finally {
                factory.Release();
            }

            TrackEvent.debug("Using RDP ActiveX control " + clsid.toGuidString() + " of " + library);
            return new RdpActiveXControl(controlRef.getValue());
        }

        throw new IllegalStateException("No Remote Desktop ActiveX control could be created from " + library);
    }

    private final RdpActiveXDispatch dispatch;

    private RdpActiveXControl(Pointer dispatch) {
        this.dispatch = new RdpActiveXDispatch(new Dispatch(dispatch));
    }

    Pointer getPointer() {
        return dispatch.getDispatchPointer();
    }

    boolean isConnected() {
        return dispatch.getInt("Connected") == 1;
    }

    boolean isDisconnected() {
        return dispatch.getInt("Connected") == 0;
    }

    void connect(RdpActiveXConnectionSettings s) {
        dispatch.put("Server", s.getHost());
        if (s.getUsername() != null) {
            dispatch.put("UserName", s.getUsername());
        }
        if (s.getDomain() != null) {
            dispatch.put("Domain", s.getDomain());
        }
        dispatch.put("DesktopWidth", s.getWidth());
        dispatch.put("DesktopHeight", s.getHeight());
        if (s.getTitle() != null) {
            dispatch.put("FullScreenTitle", s.getTitle());
        }
        if (s.isFullScreen() && !s.isMultimon()) {
            dispatch.put("FullScreen", true);
        }
        if (s.getScale() != 100) {
            putExtendedProperty("DesktopScaleFactor", s.getScale());
            putExtendedProperty("DeviceScaleFactor", 100);
        }

        if (s.isRemoteApp()) {
            try (var remoteProgram = dispatch.newestChild("RemoteProgram", 1, 1)) {
                remoteProgram.put("RemoteProgramMode", true);
            }
        }

        if (s.isNewOutputPresenter()) {
            putExtendedProperty("RequestUseNewOutputPresenter", new Variant.VARIANT(true));
        }

        try (var advanced = dispatch.newestChild("AdvancedSettings", 9, 1)) {
            advanced.put("RDPPort", s.getPort());
            advanced.put("EnableCredSspSupport", true);
            // Scale the existing desktop until the server has applied a resolution update, otherwise there are
            // scrollbars. A spanned desktop already has the size of the window
            advanced.put("SmartSizing", !s.isMultimon());

            RdpActiveXOptions.apply(
                    s.getOptions(),
                    dispatch,
                    advanced,
                    (name, value) -> putExtendedProperty(name, new Variant.VARIANT(value)));

            if (s.getPreconnectionBlob() != null) {
                configureHyperv(advanced, s);
            }

            if (s.isMultimon()) {
                // The control only spans the screens covered by the window of the container
                advanced.put("ContainerHandledFullScreen", 1);
            }
        }

        if (s.isMultimon()) {
            enableMultimon();
        }

        if (s.getGatewayHost() != null) {
            configureGateway(s);
        }

        if (s.getPassword() != null) {
            // IMsTscNonScriptable::put_ClearTextPassword
            invokeInterface("{c1e6743a-41c1-4a74-832a-0dd06c1c7a0e}", 3, s.getPassword());
        }

        dispatch.call("Connect");
    }

    void startProgram(String program, String arguments) {
        try (var remoteProgram = dispatch.newestChild("RemoteProgram", 1, 1)) {
            remoteProgram.call(
                    "ServerStartProgram",
                    new Variant.VARIANT(program),
                    new Variant.VARIANT(""),
                    new Variant.VARIANT(""),
                    new Variant.VARIANT(false),
                    new Variant.VARIANT(arguments != null ? arguments : ""),
                    new Variant.VARIANT(false));
        }
    }

    private void enableMultimon() {
        try {
            dispatch.put("FullScreen", true);
            // IMsRdpClientNonScriptable5::put_UseMultimon with VARIANT_TRUE
            var itf = RdpActiveXComObject.query(getPointer(), "{4f6996d5-d7b1-412c-b0ff-063718566907}");
            try {
                itf.invokeChecked(53, (short) -1);
            } finally {
                itf.Release();
            }
            TrackEvent.debug("Enabled multiple monitors for RDP session");
        } catch (Throwable t) {
            RdpActiveXHost.report(
                    ErrorEventFactory.fromThrowable("Unable to enable multiple monitors", t).omit());
        }
    }

    void setFullScreen(boolean value) {
        dispatch.put("FullScreen", value);
    }

    void disconnect() {
        dispatch.call("Disconnect");
    }

    String getErrorDescription(int reason) {
        var extendedReason = dispatch.getInt("ExtendedDisconnectReason");
        return dispatch.callForString(
                "GetErrorDescription", new Variant.VARIANT(reason), new Variant.VARIANT(extendedReason));
    }

    void release() {
        dispatch.close();
    }

    void updateDisplay(int width, int height, int scale) {
        // desktopWidth, desktopHeight, physicalWidth, physicalHeight (mm at 96 dpi), orientation, desktopScale,
        // deviceScale
        dispatch.call(
                "UpdateSessionDisplaySettings",
                new Variant.VARIANT(width),
                new Variant.VARIANT(height),
                new Variant.VARIANT((int) Math.round(width * 25.4 / 96)),
                new Variant.VARIANT((int) Math.round(height * 25.4 / 96)),
                new Variant.VARIANT(0),
                new Variant.VARIANT(scale),
                new Variant.VARIANT(100));
    }

    private void configureGateway(RdpActiveXConnectionSettings s) {
        // The gateway credentials were added in the second version
        try (var transport = dispatch.newestChild("TransportSettings", 4, 2)) {
            transport.put("GatewayHostname", s.getGatewayHost());
            // Always use the gateway with the explicit settings
            transport.put("GatewayUsageMethod", 1);
            transport.put("GatewayProfileUsageMethod", 1);
            if (s.getGatewayPassword() == null) {
                // Any authentication method, for gateways that don't require a password
                transport.put("GatewayCredsSource", 4);
                return;
            }

            // Username and password
            transport.put("GatewayCredsSource", 0);
            transport.put("GatewayUsername", s.getGatewayUsername());
            if (s.getGatewayDomain() != null) {
                transport.put("GatewayDomain", s.getGatewayDomain());
            }
            transport.put("GatewayPassword", s.getGatewayPassword());
        }
    }

    private void configureHyperv(RdpActiveXDispatch advanced, RdpActiveXConnectionSettings s) {
        advanced.put("PCB", s.getPreconnectionBlob());
        advanced.put("AuthenticationServiceClass", "Microsoft Virtual Console Service");
        advanced.put("NegotiateSecurityLayer", false);

        if (s.getUsername() == null) {
            // Authenticate to the host as the current Windows user, like vmconnect does
            putExtendedProperty("DisableCredentialsDelegation", new Variant.VARIANT(true));
        }
    }

    private void putExtendedProperty(String name, int value) {
        var variant = new Variant.VARIANT();
        variant.setValue(Variant.VT_UI4, new WinDef.ULONG(value));
        putExtendedProperty(name, variant);
    }

    private void putExtendedProperty(String name, Variant.VARIANT value) {
        // IMsRdpExtendedSettings::put_Property
        invokeInterface("{302d8188-0052-4807-806a-362b628f9ac5}", 3, name, value);
    }

    private void invokeInterface(String iid, int slot, String bstr, Object... rest) {
        var itf = RdpActiveXComObject.query(getPointer(), iid);
        try {
            itf.invokeWithBstr(slot, bstr, rest);
        } finally {
            itf.Release();
        }
    }
}
