package io.xpipe.app.beacon.mcp;

import io.xpipe.app.agent.AgentLauncher;
import io.xpipe.app.beacon.AppBeaconServer;
import io.xpipe.app.beacon.BeaconClientException;
import io.xpipe.app.core.AppNames;
import io.xpipe.app.core.mode.AppOperationMode;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.ProcessOutputException;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStorage;
import io.xpipe.app.storage.DataStorageQuery;
import io.xpipe.app.storage.DataStoreEntry;
import io.xpipe.app.storage.DataStoreEntryRef;
import io.xpipe.app.store.ShellStore;
import io.xpipe.app.util.FilePath;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema;
import lombok.SneakyThrows;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

public interface McpToolHandler
        extends BiFunction<McpSyncServerExchange, McpSchema.CallToolRequest, McpSchema.CallToolResult> {

    @Override
    @SneakyThrows
    default McpSchema.CallToolResult apply(
            McpSyncServerExchange mcpSyncServerExchange, McpSchema.CallToolRequest callToolRequest) {
        if (AppOperationMode.isInShutdown()) {
            return McpResults.error(AppNames.ofCurrent().getName() + " is shutting down");
        }

        var req = new ToolRequest(mcpSyncServerExchange, callToolRequest);
        try {
            req.checkAllowedTool();
            try {
                return handle(req);
            } catch (IOException e) {
                // A write to a failed command only reports the closed pipe, the actual error is thrown when closing
                // the stream afterwards
                for (var suppressed : e.getSuppressed()) {
                    if (suppressed instanceof ProcessOutputException pex) {
                        throw pex;
                    }
                }
                throw e;
            }
        } catch (BeaconClientException | ProcessOutputException e) {
            ErrorEventFactory.fromThrowable(e).expected().omit().handle();
            return errorResult(e);
        } catch (Throwable e) {
            var event = ErrorEventFactory.fromThrowable(e).omit().handle();
            if (!event.isReportable()) {
                return errorResult(e);
            }

            // Marks bugs on the XPipe side, so that agents don't try to work around them
            return McpResults.error("Internal XPipe error (" + e.getClass().getName() + "): "
                    + (e.getMessage() != null ? e.getMessage() : "<no message>"));
        }
    }

    private static McpSchema.CallToolResult errorResult(Throwable e) {
        return McpResults.error(e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
    }

    McpSchema.CallToolResult handle(ToolRequest request) throws Exception;

    class ToolRequest {

        protected final McpSyncServerExchange exchange;
        protected final McpSchema.CallToolRequest request;
        private final McpSessionContext session;

        public ToolRequest(McpSyncServerExchange exchange, McpSchema.CallToolRequest request) {
            this.exchange = exchange;
            this.request = request;
            this.session = McpSessionContext.of(exchange.transportContext());
        }

        public McpSchema.CallToolRequest getRawRequest() {
            return request;
        }

        private Object getArgument(String key) {
            return request.arguments() != null ? request.arguments().get(key) : null;
        }

        public Optional<String> getOptionalStringArgument(String key) {
            var o = getArgument(key);
            if (o == null) {
                return Optional.empty();
            }

            if (!(o instanceof String s) || s.isBlank()) {
                return Optional.empty();
            }

            return Optional.of(s);
        }

        public String getStringArgument(String key) throws BeaconClientException {
            return getStringArgument(key, false);
        }

        public String getStringArgument(String key, boolean allowBlank) throws BeaconClientException {
            var o = getArgument(key);
            if (o == null) {
                throw new BeaconClientException("Missing argument for key " + key);
            }

            if (!(o instanceof String s) || (!allowBlank && s.isBlank())) {
                throw new BeaconClientException("Invalid argument for key " + key);
            }

            return s;
        }

        public Optional<Boolean> getOptionalBooleanArgument(String key) {
            var o = getArgument(key);
            if (o == null) {
                return Optional.empty();
            }

            if (!(o instanceof Boolean b)) {
                return Optional.empty();
            }

            return Optional.of(b);
        }

        public Optional<Integer> getOptionalIntegerArgument(String key) throws BeaconClientException {
            var o = getArgument(key);
            if (o == null) {
                return Optional.empty();
            }

            if (!(o instanceof Number n)) {
                throw new BeaconClientException("Invalid argument for key " + key);
            }

            return Optional.of(n.intValue());
        }

        public boolean getBooleanArgument(String key) throws BeaconClientException {
            var o = getArgument(key);
            if (o == null) {
                throw new BeaconClientException("Missing argument for key " + key);
            }

            if (!(o instanceof Boolean b)) {
                throw new BeaconClientException("Invalid argument for key " + key);
            }

            return b;
        }

        public Optional<FilePath> getOptionalFilePath(ShellControl sc, String key) throws Exception {
            if (getOptionalStringArgument(key).isEmpty()) {
                return Optional.empty();
            }

            return Optional.of(getFilePath(sc, key));
        }

        public FilePath getFilePath(ShellControl sc, String key) throws Exception {
            var s = getStringArgument(key);
            var path = FilePath.parse(s);
            if (path == null) {
                throw new BeaconClientException("Invalid argument for key " + key);
            }

            var dumbMode = sc.getShellDialect().getDumbMode();
            if (!dumbMode.supportsAnyPossibleInteraction()) {
                try {
                    dumbMode.throwIfUnsupported();
                } catch (UnsupportedOperationException e) {
                    throw new BeaconClientException(e.getMessage());
                }
                throw new BeaconClientException("The shell of this system does not support file paths");
            }

            path = path.resolveTildeHome(sc.view().userHome());
            // Local file operations don't run in the shell, so a relative path would otherwise be resolved against
            // the working directory of XPipe instead of the one of the shell session, which commands use
            if (!path.isAbsolute()) {
                path = sc.view().pwd().join(path.toString());
            }
            return path;
        }

        public DataStoreEntryRef<?> getDataStoreRef(String name) throws BeaconClientException {
            // Restricted sessions must not be able to find out anything about other entries, e.g. via error messages
            var restricted = getRestrictedEntries();

            // Entries can also be referenced by their id, which is unique unlike their names and paths
            try {
                var byId = DataStorage.get().getStoreEntryIfPresent(UUID.fromString(name.strip()));
                if (byId.isPresent() && (restricted.isEmpty() || restricted.get().contains(byId.get()))) {
                    return byId.get().ref();
                }
            } catch (IllegalArgumentException ignored) {
            }

            var found = DataStorageQuery.queryEntry(name).stream()
                    .filter(e -> restricted.isEmpty() || restricted.get().contains(e))
                    .toList();
            if (found.isEmpty()) {
                if (restricted.isPresent()) {
                    throw createRestrictedException(restricted.get());
                }

                throw new BeaconClientException("No connection found for input " + name);
            }

            if (found.size() > 1) {
                throw new BeaconClientException("Multiple connections found: "
                        + found.stream()
                                .map(entry ->
                                        DataStorage.get().getStorePath(entry).toString())
                                .toList());
            }

            var e = found.getFirst();
            return e.ref();
        }

        public Optional<List<DataStoreEntry>> getRestrictedEntries() {
            return Optional.ofNullable(session.getRestrictedEntries());
        }

        public Optional<UUID> getApprovedSession() {
            return Optional.ofNullable(session.getSession());
        }

        public Optional<McpCancellation> getCancellation() {
            return Optional.ofNullable(session.getCancellation());
        }

        public boolean isToolAllowed(String name) {
            return session.isToolAllowed(name);
        }

        public void checkAllowedTool() throws BeaconClientException {
            if (!isToolAllowed(request.name())) {
                throw new BeaconClientException("The tool " + request.name() + " is not available in this session");
            }
        }

        public void checkUnrestricted() throws BeaconClientException {
            if (getRestrictedEntries().isPresent()) {
                throw new BeaconClientException("This operation is not available in this session");
            }
        }

        public void checkAllowedEntry(DataStoreEntry entry) throws BeaconClientException {
            var restricted = getRestrictedEntries();
            if (restricted.isPresent() && !restricted.get().contains(entry)) {
                throw createRestrictedException(restricted.get());
            }

            if (AgentLauncher.isInteractionDisabled(entry)) {
                throw new BeaconClientException("Agent interaction with connection "
                        + DataStorage.get().getStorePath(entry).toString() + " is disabled by the category setting");
            }
        }

        private BeaconClientException createRestrictedException(List<DataStoreEntry> restricted) {
            // The tools expect the ids, the names are only there to tell the systems apart
            var systems = restricted.stream()
                    .map(e -> DataStorage.get().getStoreEntryDisplayName(e) + " (id " + e.getUuid() + ")")
                    .collect(Collectors.joining(", "));
            return new BeaconClientException(restricted.size() == 1
                    ? "This session is restricted to the system " + systems
                    : "This session is restricted to the systems " + systems);
        }

        // The session of the system given by the argument
        public ShellControl getShellControl(String key, boolean mutation) throws Exception {
            var ref = getShellStoreRef(getStringArgument(key), mutation);
            return getShellControl(ref);
        }

        // Agents get their own sessions, so that they don't change each other's working directory or environment
        // and cancelling a command of one agent doesn't kill a command of another one.
        // Other clients share one session per system
        public ShellControl getShellControl(DataStoreEntryRef<ShellStore> ref) throws Exception {
            var owner = getRestrictedEntries().isPresent() ? getApprovedSession().orElse(null) : null;
            return AppBeaconServer.get().getCache().getOrStart(ref, owner, false).getControl();
        }

        public DataStoreEntryRef<ShellStore> getShellStoreRef(String name, boolean mutation)
                throws BeaconClientException {
            var ref = getDataStoreRef(name);
            checkAllowedEntry(ref.get());
            var isShell = ref.getStore() instanceof ShellStore;
            if (!isShell) {
                throw new BeaconClientException("Connection "
                        + DataStorage.get().getStorePath(ref.get()).toString() + " is not a shell connection");
            }

            var disableMutation =
                    DataStorage.get().getEffectiveCategoryConfig(ref.get()).getDontAllowScripts();
            if (mutation && disableMutation != null && disableMutation) {
                throw new BeaconClientException("Modifications to connection "
                        + DataStorage.get().getStorePath(ref.get()).toString()
                        + " is disabled by the category setting");
            }

            return ref.asNeeded();
        }
    }
}
