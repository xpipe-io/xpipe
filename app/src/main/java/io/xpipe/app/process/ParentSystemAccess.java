package io.xpipe.app.process;

import io.xpipe.app.util.FilePath;

public interface ParentSystemAccess {

    static boolean isEquivalent(ParentSystemAccess access1, ParentSystemAccess access2) throws Exception {
        return access1.supportsAnyAccess() == access2.supportsAnyAccess()
                && access1.samePermissions() == access2.samePermissions()
                && access1.supportsSameUsers() == access2.supportsSameUsers()
                && access1.supportsFileSystemAccess() == access2.supportsFileSystemAccess()
                && access1.supportsSharedNetwork() == access2.supportsSharedNetwork()
                && access1.supportsExecutables() == access2.supportsExecutables()
                && access1.supportsExecutableEnvironment() == access2.supportsExecutableEnvironment()
                && access1.isIdentity() == access2.isIdentity();
    }

    static ParentSystemAccess none() {
        return new ParentSystemAccess() {
            @Override
            public boolean samePermissions() {
                return false;
            }

            @Override
            public boolean supportsSameUsers() {
                return false;
            }

            @Override
            public boolean supportsFileSystemAccess() {
                return false;
            }

            @Override
            public boolean supportsExecutables() {
                return false;
            }

            @Override
            public boolean supportsExecutableEnvironment() {
                return false;
            }

            @Override
            public boolean supportsSharedNetwork() {
                return false;
            }

            @Override
            public FilePath translateFromLocalSystemPath(FilePath path) {
                throw new UnsupportedOperationException();
            }

            @Override
            public FilePath translateToLocalSystemPath(FilePath path) {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean isIdentity() {
                return false;
            }
        };
    }

    static ParentSystemAccess identity() {
        return new ParentSystemAccess() {
            @Override
            public boolean samePermissions() {
                return true;
            }

            @Override
            public boolean supportsSameUsers() {
                return true;
            }

            @Override
            public boolean supportsFileSystemAccess() {
                return true;
            }

            @Override
            public boolean supportsExecutables() {
                return true;
            }

            @Override
            public boolean supportsExecutableEnvironment() {
                return true;
            }

            @Override
            public boolean supportsSharedNetwork() {
                return true;
            }

            @Override
            public FilePath translateFromLocalSystemPath(FilePath path) {
                return path;
            }

            @Override
            public FilePath translateToLocalSystemPath(FilePath path) {
                return path;
            }

            @Override
            public boolean isIdentity() {
                return true;
            }
        };
    }

    static ParentSystemAccess combine(ParentSystemAccess a1, ParentSystemAccess a2) {
        return new ParentSystemAccess() {
            @Override
            public boolean samePermissions() {
                return a1.samePermissions() && a2.samePermissions();
            }

            @Override
            public boolean supportsSameUsers() {
                return a1.supportsSameUsers() && a2.supportsSameUsers();
            }

            @Override
            public boolean supportsFileSystemAccess() {
                return a1.supportsFileSystemAccess() && a2.supportsFileSystemAccess();
            }

            @Override
            public boolean supportsExecutables() throws Exception {
                return a1.supportsExecutables() && a2.supportsExecutables();
            }

            @Override
            public boolean supportsExecutableEnvironment() {
                return a1.supportsExecutableEnvironment() && a2.supportsExecutableEnvironment();
            }

            @Override
            public boolean supportsSharedNetwork() throws Exception {
                return a1.supportsSharedNetwork() && a2.supportsSharedNetwork();
            }

            @Override
            public FilePath translateFromLocalSystemPath(FilePath path) throws Exception {
                return a2.translateFromLocalSystemPath(a1.translateFromLocalSystemPath(path));
            }

            @Override
            public FilePath translateToLocalSystemPath(FilePath path) throws Exception {
                return a1.translateToLocalSystemPath(a2.translateToLocalSystemPath(path));
            }

            @Override
            public boolean isIdentity() {
                return a1.isIdentity() && a2.isIdentity();
            }
        };
    }

    static ParentSystemAccess userChange() {
        return new ParentSystemAccess() {
            @Override
            public boolean samePermissions() {
                return false;
            }

            @Override
            public boolean supportsSameUsers() {
                return true;
            }

            @Override
            public boolean supportsFileSystemAccess() {
                return true;
            }

            @Override
            public boolean supportsExecutables() {
                return true;
            }

            @Override
            public boolean supportsExecutableEnvironment() {
                return true;
            }

            @Override
            public boolean supportsSharedNetwork() {
                return true;
            }

            @Override
            public FilePath translateFromLocalSystemPath(FilePath path) {
                return path;
            }

            @Override
            public FilePath translateToLocalSystemPath(FilePath path) {
                return path;
            }

            @Override
            public boolean isIdentity() {
                return false;
            }
        };
    }

    default boolean supportsAnyAccess() {
        return supportsFileSystemAccess();
    }

    boolean samePermissions();

    boolean supportsSameUsers();

    boolean supportsFileSystemAccess();

    boolean supportsExecutables() throws Exception;

    boolean supportsExecutableEnvironment();

    // Whether services that listen on localhost of the parent system can be reached via localhost
    boolean supportsSharedNetwork() throws Exception;

    FilePath translateFromLocalSystemPath(FilePath path) throws Exception;

    FilePath translateToLocalSystemPath(FilePath path) throws Exception;

    boolean isIdentity();
}
