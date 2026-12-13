package io.xpipe.app.fs;

import lombok.Value;

public sealed interface FileInfo permits FileInfo.Windows, FileInfo.Unix {

    boolean explicitlyHidden();

    boolean possiblyExecutable();

    @Value
    class Windows implements FileInfo {

        String attributes;

        @Override
        public boolean explicitlyHidden() {
            return attributes.contains("h");
        }

        @Override
        public boolean possiblyExecutable() {
            return true;
        }
    }

    @Value
    class Unix implements FileInfo {

        String permissions;
        Long uid;
        String user;
        Long gid;
        String group;

        @Override
        public boolean explicitlyHidden() {
            return false;
        }

        @Override
        public boolean possiblyExecutable() {
            // Lowercase s and t mean that the execute bit is set as well
            return permissions == null
                    || permissions.contains("x")
                    || permissions.contains("s")
                    || permissions.contains("t");
        }
    }
}
