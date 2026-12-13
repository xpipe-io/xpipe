package io.xpipe.app.agent;

import io.xpipe.app.process.ShellDialect;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.store.RawShellSessionStore;
import io.xpipe.app.util.FilePath;

import lombok.Builder;
import lombok.Singular;
import lombok.Value;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Value
@Builder(toBuilder = true)
public class AgentLaunchConfig {

    @Singular
    List<DataStoreEntry> entries;

    String initialPrompt;
    // For agents that can't use the tools in an initial prompt, it is passed in the system prompt instead
    String initialTask;
    FilePath directory;
    boolean checkConnection;
    boolean showTutorial;

    @Singular("systemInfo")
    Map<UUID, SystemInfo> systemInfo;

    // Interactive sessions to use for systems instead of their own command line, e.g. the console of a VM
    @Singular("rawShellSession")
    Map<UUID, RawShellSessionStore.Instance> rawShellSessions;

    UUID mcpSession;
    AgentHost host;

    public UUID getId() {
        if (entries.size() == 1) {
            return entries.getFirst().getUuid();
        }

        // Stable for the same set of systems, so that the files of a previous launch are reused
        var joined = entries.stream()
                .map(e -> e.getUuid().toString())
                .sorted()
                .collect(Collectors.joining(","));
        return UUID.nameUUIDFromBytes(joined.getBytes(StandardCharsets.UTF_8));
    }

    public String getDisplayName() {
        return entries.stream()
                .map(e -> DataStorage.get().getStoreEntryDisplayName(e))
                .collect(Collectors.joining(", "));
    }

    // Terminal tabs only have little space, so only the first systems are listed
    public String getShortDisplayName() {
        var shown = entries.stream()
                .limit(3)
                .map(e -> DataStorage.get().getStoreEntryDisplayName(e))
                .collect(Collectors.joining(", "));
        if (shown.length() > 40) {
            var end = Character.isHighSurrogate(shown.charAt(38)) ? 38 : 39;
            shown = shown.substring(0, end) + "…";
        }
        return entries.size() > 3 ? shown + " +" + (entries.size() - 3) : shown;
    }

    public boolean isMultiSystem() {
        return entries.size() > 1;
    }

    public boolean isAnyInteractiveOnly() {
        return systemInfo.values().stream().anyMatch(SystemInfo::isInteractiveOnly);
    }

    public boolean isAllInteractiveOnly() {
        return !systemInfo.isEmpty() && systemInfo.values().stream().allMatch(SystemInfo::isInteractiveOnly);
    }

    @Value
    @Builder(toBuilder = true)
    public static class SystemInfo {

        String osName;
        ShellDialect shellDialect;
        String user;
        boolean regularShell;
        String interactiveSessionId;
        boolean windows;
        boolean sudo;

        // Systems without a regular shell are only used through an interactive session to their command line
        public boolean isInteractiveOnly() {
            return !regularShell;
        }
    }
}
