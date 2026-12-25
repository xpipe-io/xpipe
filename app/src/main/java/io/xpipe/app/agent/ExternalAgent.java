package io.xpipe.app.agent;

import io.xpipe.app.core.AppCache;
import io.xpipe.app.core.AppI18n;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.prefs.*;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.terminal.TerminalLaunch;
import io.xpipe.app.util.LombokHelper;
import io.xpipe.app.webtop.WebtopApp;

import javafx.beans.value.ObservableValue;

import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.util.ArrayList;
import java.util.List;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
public interface ExternalAgent extends PrefsValue, PrefsCapabilityProvider {

    static ExternalAgent determineDefault(ExternalAgent existing) {
        if (AppCache.getBoolean("agentDetected", false)) {
            return existing;
        }

        AppCache.update("agentDetected", true);
        // The agent might be installed on an agent proxy, so it can't be validated locally
        if (existing != null) {
            return existing;
        }

        for (var c : getClasses()) {
            var agent = (ExternalAgent) LombokHelper.build(c);
            if (agent instanceof ExternalApplicationType app && app.isAvailable()) {
                return agent;
            }
        }

        return null;
    }

    static List<Class<?>> getClasses() {
        var l = new ArrayList<Class<?>>();
        l.add(ClaudeCodeAgent.class);
        l.add(CodexAgent.class);
        l.add(CopilotAgent.class);
        l.add(GrokAgent.class);
        l.add(QwenAgent.class);
        l.add(OpenCodeAgent.class);
        l.add(PiAgent.class);
        l.add(HermesAgent.class);
        l.add(JunieAgent.class);
        l.add(AntigravityAgent.class);
        l.add(WarpAgent.class);
        return l;
    }

    default void checkLaunchable() throws Exception {}

    // Called for all agents when any agent is launched on the proxy
    default void prepareProxy(DataStoreEntryRef<ShellStore> proxy) {}

    TerminalLaunch prepareLaunch(AgentLaunchConfig configuration) throws Exception;

    String getWebsite();

    List<WebtopApp> getRequiredWebtopApps();

    default boolean supportsInitialPromptTools() {
        return true;
    }

    default boolean supportsExclusiveMcpAccess() {
        return false;
    }

    default boolean supportsLocalSandbox() {
        return false;
    }

    @Override
    default PrefsCapabilities getCapabilities() {
        var caps = new ArrayList<PrefsCapability>();
        caps.add(PrefsCapability.of(
                "agentCapabilityExclusiveMcp", PrefsCapability.Type.of(supportsExclusiveMcpAccess())));
        if (AgentProxyManager.isLocalSandboxApplicable()) {
            caps.add(PrefsCapability.of("agentCapabilitySandbox", PrefsCapability.Type.of(supportsLocalSandbox())));
        }
        caps.add(PrefsCapability.of(
                "agentCapabilityInitialPrompt", PrefsCapability.Type.of(supportsInitialPromptTools())));
        return PrefsCapabilities.of(caps);
    }

    default ObservableValue<String> getDisplayName() {
        return AppI18n.observable(LombokHelper.getJsonTypeId(getClass()));
    }
}
