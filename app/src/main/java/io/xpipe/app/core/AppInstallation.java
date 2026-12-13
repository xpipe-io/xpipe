package io.xpipe.app.core;

import io.xpipe.app.util.OsType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public abstract class AppInstallation {

    private static final Windows WINDOWS = AppProperties.get().isImage()
            ? new Windows(determineCurrentInstallationBasePath())
            : new WindowsDev(
                    determineDefaultInstallationBasePath(AppProperties.get().isStaging()),
                    determineCurrentInstallationBasePath());
    private static final Linux LINUX = AppProperties.get().isImage()
            ? new Linux(determineCurrentInstallationBasePath())
            : new LinuxDev(
                    determineDefaultInstallationBasePath(AppProperties.get().isStaging()),
                    determineCurrentInstallationBasePath());
    private static final MacOs MACOS = AppProperties.get().isImage()
            ? new MacOs(determineCurrentInstallationBasePath())
            : new MacOsDev(
                    determineDefaultInstallationBasePath(AppProperties.get().isStaging()),
                    determineCurrentInstallationBasePath());
    private final Path base;

    private AppInstallation(Path base) {
        this.base = base;
    }

    public static AppInstallation ofCurrent() {
        return switch (OsType.ofLocal()) {
            case OsType.Windows ignored -> WINDOWS;
            case OsType.Linux ignored -> LINUX;
            case OsType.MacOs ignored -> MACOS;
        };
    }

    public static AppInstallation ofDefault() {
        return ofDefault(AppProperties.get().isStaging());
    }

    public static AppInstallation ofDefault(boolean stage) {
        var def = determineDefaultInstallationBasePath(stage);
        return switch (OsType.ofLocal()) {
            case OsType.Windows ignored -> new Windows(def);
            case OsType.Linux ignored -> new Linux(def);
            case OsType.MacOs ignored -> new MacOs(def);
        };
    }

    public static AppInstallation.Windows ofWindows() {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            throw new IllegalStateException();
        }

        return WINDOWS;
    }

    public static AppInstallation.Linux ofLinux() {
        if (OsType.ofLocal() != OsType.LINUX) {
            throw new IllegalStateException();
        }

        return LINUX;
    }

    public static AppInstallation.MacOs ofMacOs() {
        if (OsType.ofLocal() != OsType.MACOS) {
            throw new IllegalStateException();
        }

        return MACOS;
    }

    private static Path determineDefaultInstallationBasePath(boolean stage) {
        return switch (OsType.ofLocal()) {
            case OsType.Linux ignored -> {
                yield Path.of(stage ? "/opt/xpipe-ptb" : "/opt/xpipe");
            }
            case OsType.MacOs ignored -> {
                yield Path.of(stage ? "/Applications/XPipe PTB.app" : "/Applications/XPipe.app");
            }
            case OsType.Windows ignored -> {
                var pg = AppSystemInfo.ofWindows().getProgramFiles();
                var systemPath = pg.resolve(AppNames.ofCurrent().getName());
                if (Files.exists(systemPath)) {
                    yield systemPath;
                }

                var ad = AppSystemInfo.ofWindows().getLocalAppData();
                yield ad.resolve(AppNames.ofCurrent().getName());
            }
        };
    }

    private static Path determineCurrentInstallationBasePath() {
        var command = ProcessHandle.current().info().command();
        // We should always have a command associated with the current process, otherwise something went seriously wrong
        if (command.isEmpty()) {
            var javaHome = System.getProperty("java.home");
            var javaExec = toRealPathIfPossible(Path.of(javaHome, "bin", "java"));
            var path = getInstallationBasePathForJavaExecutable(javaExec);
            return path;
        }

        // Resolve any possible links to a real path
        Path path = toRealPathIfPossible(Path.of(command.get()));
        // Check if the process was started using a relative path, and adapt it if necessary
        if (!path.isAbsolute()) {
            path = toRealPathIfPossible(Path.of(System.getProperty("user.dir")).resolve(path));
        }

        var name = path.getFileName().toString();
        // Check if we launched the JVM via a start script instead of the native executable
        if (name.endsWith("java") || name.endsWith("java.exe")) {
            // If we are not an image, we are probably running in a development environment where we want to use the
            // working directory
            var isImage = AppProperties.get().isImage();
            if (!isImage) {
                var cwd = toRealPathIfPossible(Path.of(System.getProperty("user.dir")));
                var valid = Files.exists(cwd.resolve("app")) && Files.exists(cwd.resolve("lang"));
                if (!valid) {
                    throw new IllegalArgumentException(
                            "Development build launched in wrong working directory, expected project root but got "
                                    + cwd);
                }
                return cwd;
            }
            return getInstallationBasePathForJavaExecutable(path);
        } else {
            var dir = getInstallationBasePathForLauncherExecutable(path);
            return toRealPathIfPossible(dir);
        }
    }

    private static Path getInstallationBasePathForLauncherExecutable(Path executable) {
        // Resolve root path of installation relative to executable in a JPackage installation
        return switch (OsType.ofLocal()) {
            case OsType.Linux ignored -> {
                yield executable.getParent().getParent();
            }
            case OsType.MacOs ignored -> {
                yield executable.getParent().getParent().getParent();
            }
            case OsType.Windows ignored -> {
                // Check for linked CLI executable on Windows
                if (AppProperties.get().getRunMode().isCli()) {
                    var parent = executable.getParent();
                    if (parent.getFileName().toString().equals("bin")) {
                        yield parent.getParent();
                    }
                }

                yield executable.getParent();
            }
        };
    }

    private static Path getInstallationBasePathForJavaExecutable(Path executable) {
        // Resolve root path of installation relative to executable in a JPackage installation
        return switch (OsType.ofLocal()) {
            case OsType.Linux ignored -> {
                yield executable.getParent().getParent().getParent().getParent();
            }
            case OsType.MacOs ignored -> {
                yield executable
                        .getParent()
                        .getParent()
                        .getParent()
                        .getParent()
                        .getParent()
                        .getParent();
            }
            case OsType.Windows ignored -> {
                yield executable.getParent().getParent().getParent();
            }
        };
    }

    private static Path toRealPathIfPossible(Path p) {
        try {
            // Under certain conditions, e.g. when running on a ramdisk, path resolution might fail.
            // This is however not a big problem in that case, so we ignore it
            return p.toRealPath();
        } catch (IOException e) {
            return p;
        }
    }

    public Path getBaseInstallationPath() {
        return base;
    }

    public abstract Path getDaemonDebugScriptPath();

    public abstract Path getLangPath();

    public abstract Path getFontsPath();

    public abstract Path getCliExecutablePath();

    public abstract Path getDaemonExecutablePath();

    public abstract Path getLogoPath();

    public abstract Path getRuntimePath();

    public static class Windows extends AppInstallation {

        private Windows(Path base) {
            super(base);
        }

        public boolean isSystemWide() {
            return !getBaseInstallationPath()
                    .startsWith(AppSystemInfo.ofWindows().getUserHome());
        }

        @Override
        public Path getDaemonDebugScriptPath() {
            return getBaseInstallationPath()
                    .resolve("scripts", AppNames.ofCurrent().getExecutableName() + "_debug.bat");
        }

        @Override
        public Path getCliExecutablePath() {
            return getBaseInstallationPath().resolve("xpipe.exe");
        }

        @Override
        public Path getLangPath() {
            return getBaseInstallationPath().resolve("lang");
        }

        @Override
        public Path getFontsPath() {
            return getBaseInstallationPath().resolve("fonts");
        }

        @Override
        public Path getDaemonExecutablePath() {
            return getBaseInstallationPath().resolve(AppNames.ofCurrent().getExecutableName() + ".exe");
        }

        @Override
        public Path getLogoPath() {
            return getBaseInstallationPath().resolve("logo.ico");
        }

        @Override
        public Path getRuntimePath() {
            return getBaseInstallationPath().resolve("runtime");
        }
    }

    public static class WindowsDev extends Windows {

        private final Path devBase;

        private WindowsDev(Path base, Path devBase) {
            super(base);
            this.devBase = devBase;
        }

        @Override
        public Path getLangPath() {
            return devBase.resolve("lang");
        }

        @Override
        public Path getFontsPath() {
            return devBase.resolve("dist", "fonts");
        }

        @Override
        public Path getLogoPath() {
            return devBase.resolve("dist").resolve("logo").resolve("logo.ico");
        }
    }

    public static class Linux extends AppInstallation {

        private Linux(Path base) {
            super(base);
        }

        @Override
        public Path getRuntimePath() {
            return getBaseInstallationPath().resolve("lib", "runtime");
        }

        @Override
        public Path getDaemonDebugScriptPath() {
            return getBaseInstallationPath()
                    .resolve("scripts", AppNames.ofCurrent().getExecutableName() + "_debug.sh");
        }

        @Override
        public Path getCliExecutablePath() {
            return getBaseInstallationPath().resolve("bin", "xpipe");
        }

        @Override
        public Path getLangPath() {
            return getBaseInstallationPath().resolve("lang");
        }

        @Override
        public Path getFontsPath() {
            return getBaseInstallationPath().resolve("fonts");
        }

        @Override
        public Path getDaemonExecutablePath() {
            return getBaseInstallationPath().resolve("bin", AppNames.ofCurrent().getExecutableName());
        }

        @Override
        public Path getLogoPath() {
            return getBaseInstallationPath().resolve("logo.png");
        }
    }

    public static class LinuxDev extends Linux {

        private final Path devBase;

        private LinuxDev(Path base, Path devBase) {
            super(base);
            this.devBase = devBase;
        }

        @Override
        public Path getLangPath() {
            return devBase.resolve("lang");
        }

        @Override
        public Path getFontsPath() {
            return devBase.resolve("dist", "fonts");
        }

        @Override
        public Path getLogoPath() {
            return devBase.resolve("dist").resolve("logo").resolve("logo.png");
        }
    }

    public static class MacOs extends AppInstallation {

        private MacOs(Path base) {
            super(base);
        }

        @Override
        public Path getRuntimePath() {
            return getBaseInstallationPath().resolve("Contents", "runtime", "Contents", "Home");
        }

        @Override
        public Path getDaemonDebugScriptPath() {
            return getBaseInstallationPath()
                    .resolve(
                            "Contents",
                            "Resources",
                            "scripts",
                            AppNames.ofCurrent().getExecutableName() + "_debug.sh");
        }

        @Override
        public Path getCliExecutablePath() {
            return getBaseInstallationPath().resolve("Contents", "MacOS", "xpipe");
        }

        @Override
        public Path getLangPath() {
            return getBaseInstallationPath().resolve("Contents", "Resources", "lang");
        }

        @Override
        public Path getFontsPath() {
            return getBaseInstallationPath().resolve("Contents", "Resources", "fonts");
        }

        @Override
        public Path getDaemonExecutablePath() {
            return getBaseInstallationPath()
                    .resolve("Contents", "MacOS", AppNames.ofCurrent().getExecutableName());
        }

        @Override
        public Path getLogoPath() {
            return getBaseInstallationPath()
                    .resolve("Contents")
                    .resolve("Resources")
                    .resolve("xpipe.icns");
        }
    }

    public static class MacOsDev extends MacOs {

        private final Path devBase;

        private MacOsDev(Path base, Path devBase) {
            super(base);
            this.devBase = devBase;
        }

        @Override
        public Path getLangPath() {
            return devBase.resolve("lang");
        }

        @Override
        public Path getFontsPath() {
            return devBase.resolve("dist", "fonts");
        }

        @Override
        public Path getLogoPath() {
            return devBase.resolve("dist").resolve("logo").resolve("logo.icns");
        }
    }
}
