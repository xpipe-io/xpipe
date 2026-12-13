package io.xpipe.app.beacon.mcp;

import io.xpipe.app.storage.DataStoreEntry;

import io.modelcontextprotocol.common.McpTransportContext;
import lombok.Builder;
import lombok.Value;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Value
@Builder(toBuilder = true)
class McpSessionContext {

    // The approved session of the request, null for external clients
    UUID session;

    // Both null if the session is not restricted, which only sessions of agents launched by XPipe are
    List<DataStoreEntry> restrictedEntries;
    Set<String> allowedTools;

    // Only set for requests that can be cancelled
    McpCancellation cancellation;

    static McpSessionContext denyAll() {
        return builder().restrictedEntries(List.of()).allowedTools(Set.of()).build();
    }

    static McpSessionContext of(McpTransportContext context) {
        return context != null && context.get("session") instanceof McpSessionContext c
                ? c
                : builder().build();
    }

    McpTransportContext toTransportContext() {
        return McpTransportContext.create(Map.of("session", this));
    }

    boolean isToolAllowed(String name) {
        // The credentials are only available to agents launched by XPipe
        return allowedTools != null ? allowedTools.contains(name) : !name.equals("get_credentials");
    }
}
