package io.xpipe.app.beacon;

import io.xpipe.app.process.ShellControl;
import io.xpipe.app.storage.DataStoreEntry;

import lombok.Value;

import java.util.UUID;

@Value
public class BeaconShellSession {

    DataStoreEntry entry;
    ShellControl control;
    // The MCP session of an agent that uses this session exclusively, or null if it is shared
    UUID owner;
}
