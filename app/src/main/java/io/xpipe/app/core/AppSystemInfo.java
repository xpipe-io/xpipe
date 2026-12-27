package io.xpipe.app.core;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.LocalShell;
import io.xpipe.app.util.LocalExec;
import io.xpipe.app.util.OsType;

import com.sun.jna.platform.win32.*;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public abstract class AppSystemInfo {

    private static final Windows WINDOWS = new Windows();
    private static final Linux LINUX = new Linux();
    private static final MacOs MACOS = new MacOs();

    public static AppSystemInfo ofCurrent() {
        return switch (OsType.ofLocal()) {
            case OsType.Linux ignored -> ofLinux();
            case OsType.MacOs ignored -> ofMacOs();
            case OsType.Windows ignored -> ofWindows();
        };
    }

    public static Windows ofWindows() {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            throw new IllegalStateException();
        }

        return WINDOWS;
    }

    public static Linux ofLinux() {
        if (OsType.ofLocal() != OsType.LINUX) {
            throw new IllegalStateException();
        }

        return LINUX;
    }

    public static MacOs ofMacOs() {
        if (OsType.ofLocal() != OsType.MACOS) {
            throw new IllegalStateException();
        }

        return MACOS;
    }

    private static Path parsePath(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }

        try {
            return Path.of(path);
        } catch (InvalidPathException ignored) {
            return null;
        }
    }

    public abstract Path getUserHome();

    public abstract Path getDownloads();

    public abstract Path getDesktop();

    public abstract Path getTemp();

    public abstract String getUser();

    public static final class Windows extends AppSystemInfo {

        private Path userHome;
        private Path localAppData;
        private Path roamingAppData;
        private Path temp;
        private Path downloads;
        private Path desktop;
        private Path documents;
        private Path systemRoot;
        private Path programFiles;
        private Path programFilesX86;
        private Path programData;
        private List<Path> pathEntries;
        private List<String> pathExtensions;

        public List<Path> getPathEntries() {
            if (pathEntries != null) {
                return pathEntries;
            }

            var env = System.getenv("PATH");
            // Same handling as for the environment of local shells
            var value = env != null ? env.replace("\"", "") : "";
            if (value.isBlank()) {
                return (pathEntries = List.of(getSystemRoot().resolve("System32"), getSystemRoot()));
            }

            var list = new ArrayList<Path>();
            for (var entry : value.split(";")) {
                if (entry.isBlank()) {
                    continue;
                }

                try {
                    var dir = Path.of(entry.strip());
                    if (dir.isAbsolute()) {
                        list.add(dir);
                    }
                } catch (InvalidPathException ignored) {
                }
            }
            return (pathEntries = List.copyOf(list));
        }

        public List<String> getPathExtensions() {
            if (pathExtensions != null) {
                return pathExtensions;
            }

            var env = System.getenv("PATHEXT");
            return (pathExtensions = Arrays.stream(
                            (env != null && !env.isBlank() ? env : ".COM;.EXE;.BAT;.CMD").split(";"))
                    .map(s -> s.strip().toLowerCase(Locale.ROOT))
                    .filter(s -> !s.isEmpty())
                    .toList());
        }

        public Path getSystemRoot() {
            if (systemRoot != null) {
                return systemRoot;
            }

            // Querying the environment first avoids loading JNA, which is expensive for the CLI startup
            var env = AppSystemInfo.parsePath(System.getenv("SystemRoot"));
            if (env != null) {
                return (systemRoot = env);
            }

            try {
                return (systemRoot = Path.of(Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Windows)));
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            }

            return (systemRoot = Path.of("C:\\Windows"));
        }

        public Path getTemp() {
            if (temp != null) {
                return temp;
            }

            var dir = AppSystemInfo.parsePath(System.getenv("TEMP"));
            if (dir == null) {
                dir = AppSystemInfo.parsePath(System.getenv("TMP"));
            }

            if (dir == null) {
                return (temp = getLocalAppData().resolve("Temp"));
            }

            // Don't use system temp dir
            if (dir.startsWith(getSystemRoot())) {
                return (temp = getLocalAppData().resolve("Temp"));
            }

            try {
                // Replace 8.3 filename
                dir = dir.toRealPath();
            } catch (Exception ignored) {
            }
            return (temp = dir);
        }

        @Override
        public String getUser() {
            var username = System.getenv("USERNAME");
            if (username == null) {
                username = System.getProperty("user.name");
            }
            if (username == null) {
                username = "User";
            }
            return username;
        }

        public Path getProgramFiles() {
            if (programFiles != null) {
                return programFiles;
            }

            var env = AppSystemInfo.parsePath(System.getenv("ProgramFiles"));
            if (env != null) {
                return (programFiles = env);
            }

            try {
                return (programFiles = Path.of(Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_ProgramFiles)));
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            }

            var def = Path.of("C:\\Program Files");
            return (programFiles = def);
        }

        public Path getProgramFilesX86() {
            if (programFilesX86 != null) {
                return programFilesX86;
            }

            var env = AppSystemInfo.parsePath(System.getenv("ProgramFiles(x86)"));
            if (env != null) {
                return (programFilesX86 = env);
            }

            try {
                return (programFilesX86 =
                        Path.of(Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_ProgramFilesX86)));
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            }

            return (programFilesX86 = Path.of("C:\\Program Files (x86)"));
        }

        public Path getProgramData() {
            if (programData != null) {
                return programData;
            }

            var env = AppSystemInfo.parsePath(System.getenv("ProgramData"));
            if (env != null) {
                return (programData = env);
            }

            // The variable can be missing when we were launched with a restricted environment, e.g. by MCP clients
            try {
                return (programData = Path.of(Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_ProgramData)));
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            }

            return (programData = Path.of("C:\\ProgramData"));
        }

        public Path getLocalAppData() {
            if (localAppData != null) {
                return localAppData;
            }

            var dir = AppSystemInfo.parsePath(System.getenv("LOCALAPPDATA"));
            if (dir != null) {
                try {
                    // Replace 8.3 filename
                    dir = dir.toRealPath();
                } catch (Exception ignored) {
                }
                return (localAppData = dir);
            }

            try {
                return (localAppData = Path.of(Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_LocalAppData)));
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            }

            return (localAppData = getUserHome().resolve("AppData").resolve("Local"));
        }

        public Path getRoamingAppData() {
            if (roamingAppData != null) {
                return roamingAppData;
            }

            var dir = AppSystemInfo.parsePath(System.getenv("APPDATA"));
            if (dir != null) {
                try {
                    // Replace 8.3 filename
                    dir = dir.toRealPath();
                } catch (Exception ignored) {
                }
                return (roamingAppData = dir);
            }

            try {
                return (roamingAppData =
                        Path.of(Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_RoamingAppData)));
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
            }

            return (roamingAppData = getUserHome().resolve("AppData").resolve("Roaming"));
        }

        public Path getUserHome() {
            if (userHome != null) {
                return userHome;
            }

            var dir = AppSystemInfo.parsePath(System.getenv("USERPROFILE"));
            if (dir == null) {
                dir = AppSystemInfo.parsePath(System.getProperty("user.home"));
            }
            if (dir == null) {
                var username = System.getenv("USERNAME");
                if (username == null) {
                    username = System.getProperty("user.name");
                }
                if (username == null) {
                    username = "User";
                }
                dir = Path.of("C:\\Users\\" + username);
            }

            try {
                // Replace 8.3 filename
                userHome = dir.toRealPath();
            } catch (Exception ignored) {
                userHome = dir;
            }
            return userHome;
        }

        @Override
        public Path getDownloads() {
            if (downloads != null) {
                return downloads;
            }

            try {
                var r = Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Downloads);
                // Replace 8.3 filename
                return (downloads = Path.of(r).toRealPath());
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
                var fallback = getUserHome().resolve("Downloads");
                return (downloads = fallback);
            }
        }

        public Path getDocuments() {
            if (documents != null) {
                return documents;
            }

            try {
                var r = Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Documents);
                // Replace 8.3 filename
                return (documents = Path.of(r).toRealPath());
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
                var fallback = getUserHome().resolve("Documents");
                return (documents = fallback);
            }
        }

        @Override
        public Path getDesktop() {
            if (desktop != null) {
                return desktop;
            }

            try {
                var r = Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Desktop);
                // Replace 8.3 filename
                return (desktop = Path.of(r).toRealPath());
            } catch (Throwable e) {
                if (!(e instanceof Win32Exception)) {
                    ErrorEventFactory.fromThrowable(e).handle();
                }
                var fallback = getUserHome().resolve("Desktop");
                return (desktop = fallback);
            }
        }
    }

    public static class Linux extends AppSystemInfo {

        private Path downloads;
        private Path desktop;
        private Path config;
        private Path runtime;
        private Boolean vm;

        public boolean isDebianBased() {
            return Files.exists(Path.of("/etc/debian_version"));
        }

        public boolean isKde() {
            var desktop = System.getenv("XDG_CURRENT_DESKTOP");
            return desktop != null && desktop.toUpperCase(Locale.ROOT).contains("KDE");
        }

        public boolean isVirtualMachine() {
            if (vm != null) {
                return vm;
            }

            var out = LocalExec.readStdoutIfPossible("cat", "/proc/cpuinfo");
            vm = out.map(s -> s.contains("hypervisor")).orElse(false);
            return vm;
        }

        @Override
        public String getUser() {
            // USER is not reliable as su to root keeps the USER of the caller
            // user.name can however fail and return ?
            // See https://stackoverflow.com/questions/70010648/system-getpropertyuser-name-returns
            var username = System.getProperty("user.name");
            if (username != null && !username.equals("?")) {
                return username;
            }

            var env = System.getenv("USER");
            if (env != null) {
                return env;
            }

            return "user";
        }

        @Override
        public Path getUserHome() {
            var env = AppSystemInfo.parsePath(System.getenv("HOME"));
            if (env != null && env.isAbsolute()) {
                return env;
            }

            // This can actually fail and return ?
            // See https://stackoverflow.com/questions/70010648/system-getpropertyuser-name-returns
            // The env variable is actually better
            var dir = System.getProperty("user.home");
            try {
                Path.of(dir);
            } catch (InvalidPathException ignored) {
                dir = null;
            }
            if (dir == null || dir.equals("?")) {
                dir = "/";
            }
            return Path.of(dir);
        }

        @Override
        public Path getDownloads() {
            if (downloads != null) {
                return downloads;
            }

            try (var sc = LocalShell.getShell().start()) {
                var out = sc.command("xdg-user-dir DOWNLOAD").readStdoutIfPossible();
                if (out.isPresent() && !out.get().isBlank()) {
                    return (downloads = Path.of(out.get()));
                }
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).handle();
            }

            var fallback = getUserHome().resolve("Downloads");
            return (downloads = fallback);
        }

        @Override
        public Path getDesktop() {
            if (desktop != null) {
                return desktop;
            }

            try (var sc = LocalShell.getShell().start()) {
                var out = sc.command("xdg-user-dir DESKTOP").readStdoutIfPossible();
                if (out.isPresent() && !out.get().isBlank()) {
                    return (desktop = Path.of(out.get()));
                }
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).handle();
            }

            var fallback = getUserHome().resolve("Desktop");
            return (desktop = fallback);
        }

        public Path getConfigDir() {
            if (config != null) {
                return config;
            }

            var env = System.getenv("XDG_CONFIG_HOME");
            if (env != null && !env.isBlank()) {
                return (config = Path.of(env));
            } else {
                return (config = AppSystemInfo.ofLinux().getUserHome().resolve(".config"));
            }
        }

        public Path getRuntimeDir() {
            if (runtime != null) {
                return runtime;
            }

            if (System.getenv("XDG_RUNTIME_DIR") != null) {
                return (runtime = Path.of(System.getenv("XDG_RUNTIME_DIR")));
            }

            // /proc/self is owned by the uid of the current process, so we don't have to run a command to get it
            try {
                var uid = Files.getAttribute(Path.of("/proc/self"), "unix:uid");
                return (runtime = Path.of("/run/user/" + uid));
            } catch (Exception e) {
                ErrorEventFactory.fromThrowable(e).omit().expected().handle();
            }

            return (runtime = Path.of("/run/user/1000"));
        }

        @Override
        public Path getTemp() {
            return Path.of(System.getProperty("java.io.tmpdir"));
        }
    }

    public static class MacOs extends AppSystemInfo {

        @Override
        public String getUser() {
            var username = System.getProperty("user.name");
            if (username == null) {
                username = "user";
            }
            return username;
        }

        @Override
        public Path getUserHome() {
            return Path.of(System.getProperty("user.home"));
        }

        @Override
        public Path getDownloads() {
            return getUserHome().resolve("Downloads");
        }

        @Override
        public Path getDesktop() {
            return getUserHome().resolve("Desktop");
        }

        @Override
        public Path getTemp() {
            return Path.of(System.getProperty("java.io.tmpdir"));
        }
    }
}
