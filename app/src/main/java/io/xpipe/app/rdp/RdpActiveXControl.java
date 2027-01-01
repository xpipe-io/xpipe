package io.xpipe.app.rdp;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;

import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.*;
import com.sun.jna.platform.win32.COM.COMInvokeException;
import com.sun.jna.platform.win32.COM.Dispatch;
import com.sun.jna.platform.win32.COM.IDispatch;
import com.sun.jna.ptr.PointerByReference;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

final class RdpActiveXControl {

    // The controls are not made for several instances that start at the same time. Creating two at once can crash the
    // process in rdclientax.dll, so this uses the same lock as the connect
    static synchronized RdpActiveXControl create(Path library) {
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

            var controlRef = new PointerByReference();
            try (var factory = new RdpActiveXComObject(factoryRef.getValue())) {
                // IClassFactory::CreateInstance
                if (factory.invoke(3, null, IDispatch.IID_IDISPATCH, controlRef) != 0 || controlRef.getValue() == null) {
                    continue;
                }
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

    // The window settings are only set for a standalone window
    void connect(RdpActiveXConnectionSettings s, int width, int height, int scale, RdpActiveXWindowSettings window) {
        var multimon = window != null && window.isMultimon();
        try {
            dispatch.put("Server", s.getHost());
        } catch (COMInvokeException e) {
            // E_INVALIDARG
            if (e.getScode() != null && e.getScode() == 0x80070057) {
                throw ErrorEventFactory.expected(new IllegalArgumentException(
                        "Invalid RDP host \"" + s.getHost()
                                + "\". It must be a host name or IP address without a port, as the port is configured separately",
                        e));
            }
            throw e;
        }
        if (s.getUsername() != null) {
            dispatch.put("UserName", s.getUsername());
        }
        if (s.getDomain() != null) {
            dispatch.put("Domain", s.getDomain());
        }
        dispatch.put("DesktopWidth", width);
        dispatch.put("DesktopHeight", height);
        if (s.getTitle() != null) {
            // Only used for the window that the control opens for the full screen of a docked session. The control
            // limits it to MAX_PATH - 1 characters
            dispatch.put("FullScreenTitle", s.getTitle().substring(0, Math.min(s.getTitle().length(), 259)));
        }
        if (window != null && window.isFullScreen() && !multimon) {
            dispatch.put("FullScreen", true);
        }
        if (scale != 100) {
            putExtendedProperty("DesktopScaleFactor", scale);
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

        if (window == null && !s.isRemoteApp()) {
            // By default, the control only sends Windows key combinations to the server in full screen, which a
            // docked session never is. The keyboardhook option still overrides this
            try (var secured = dispatch.newestChild("SecuredSettings", 3, 2)) {
                secured.put("KeyboardHookMode", 1);
            }
        }

        try (var advanced = dispatch.newestChild("AdvancedSettings", 9, 1)) {
            advanced.put("RDPPort", s.getPort());
            advanced.put("EnableCredSspSupport", true);
            // Scale the existing desktop until the server has applied a resolution update, otherwise there are
            // scrollbars. A spanned desktop already has the size of the window
            advanced.put("SmartSizing", !multimon);
            // Otherwise the control takes the focus from any window of the application once it has connected
            advanced.put("GrabFocusOnConnect", false);

            RdpActiveXOptions.apply(
                    s.getOptions(),
                    dispatch,
                    advanced,
                    (name, value) -> putExtendedProperty(name, new Variant.VARIANT(value)));

            if (s.getPreconnectionBlob() != null) {
                configureHyperv(advanced, s);
            }

            if (window != null) {
                // The window goes full screen itself instead of the control opening its own window for it. Only then
                // the control asks to minimize the window, and supports multimon
                advanced.put("ContainerHandledFullScreen", 1);
            }
        }

        if (multimon) {
            enableMultimon(window.getSelectedMonitors());
        }

        if (s.getGatewayHost() != null) {
            configureGateway(s);
        }

        if (s.getPassword() != null) {
            // IMsTscNonScriptable::put_ClearTextPassword
            invokeInterface("{c1e6743a-41c1-4a74-832a-0dd06c1c7a0e}", 3, s.getPassword());
        }

        // The control registers its window classes in the first connect of the process. A second one at the same time
        // fails with ERROR_CLASS_ALREADY_EXISTS
        synchronized (RdpActiveXControl.class) {
            dispatch.call("Connect");
        }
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

    private void enableMultimon(List<Integer> selectedMonitors) {
        try {
            dispatch.put("FullScreen", true);
            // IMsRdpClientNonScriptable5::put_UseMultimon with VARIANT_TRUE
            try (var itf = RdpActiveXComObject.query(getPointer(), "{4f6996d5-d7b1-412c-b0ff-063718566907}")) {
                itf.invokeChecked(53, (short) -1);
            }
            if (!selectedMonitors.isEmpty()) {
                // Otherwise the session gets all screens, regardless of which ones the window covers
                var ids = selectedMonitors.stream().map(String::valueOf).collect(Collectors.joining(","));
                putExtendedProperty("SelectedMonitors", new Variant.VARIANT(ids));
            }
            TrackEvent.debug("Enabled multiple monitors for RDP session");
        } catch (Throwable t) {
            RdpActiveXHost.report(
                    ErrorEventFactory.fromThrowable("Unable to enable multiple monitors", t).omit());
        }
    }

    void setFullScreen(boolean value, boolean smartSizing) {
        try (var advanced = dispatch.newestChild("AdvancedSettings", 9, 1)) {
            advanced.put("SmartSizing", smartSizing);
        }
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

    // Applies the layout of the local screens that the session uses
    void syncDisplay() {
        dispatch.call("SyncSessionDisplaySettings");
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
        try {
            // IMsRdpExtendedSettings::put_Property
            invokeInterface("{302d8188-0052-4807-806a-362b628f9ac5}", 3, name, value);
        } finally {
            OleAuto.INSTANCE.VariantClear(value);
        }
    }

    private void invokeInterface(String iid, int slot, String bstr, Object... rest) {
        try (var itf = RdpActiveXComObject.query(getPointer(), iid)) {
            itf.invokeWithBstr(slot, bstr, rest);
        }
    }
}
