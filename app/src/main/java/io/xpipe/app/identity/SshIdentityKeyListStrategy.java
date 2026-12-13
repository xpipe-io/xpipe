package io.xpipe.app.identity;

import io.xpipe.app.process.CommandBuilder;

public interface SshIdentityKeyListStrategy extends SshIdentityStrategy {

    CommandBuilder createListCommand();
}
