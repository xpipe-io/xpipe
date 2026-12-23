package io.xpipe.app.secret;

public enum SecretQueryType {
    // Everything that is needed for a login, including one-time codes
    FULL,
    // Only the reusable password, for uses other than the login itself, e.g. sudo
    BASE
}
