package io.xpipe.app.process;

import io.xpipe.app.core.AppSystemInfo;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.OsType;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public interface OsFileSystem {

    Windows WINDOWS = new Windows();
    Unix UNIX = new Unix();
    MacOs MACOS = new MacOs();

    static OsFileSystem ofLocal() {
        return switch (OsType.ofLocal()) {
            case OsType.Windows ignored -> WINDOWS;
            case OsType.Linux ignored -> UNIX;
            case OsType.MacOs ignored -> MACOS;
        };
    }

    static OsFileSystem of(OsType.Any osType) {
        return switch (osType) {
            case OsType.Windows ignored -> WINDOWS;
            case OsType.Bsd ignored -> UNIX;
            case OsType.Linux ignored -> UNIX;
            case OsType.MacOs ignored -> MACOS;
            case OsType.Solaris ignored -> UNIX;
            case OsType.Aix ignored -> UNIX;
            case OsType.OtherUnix ignored -> UNIX;
        };
    }

    default FilePath makeFileSystemCompatible(FilePath name) {
        var split = name.split();
        var needsReplacement = split.stream()
                .skip(hasMultipleRoots() && name.isAbsolute() ? 1 : 0)
                .anyMatch(s -> !s.equals(makeSegmentCompatible(s)));
        if (!needsReplacement) {
            return name;
        }

        var p = Pattern.compile("[^/\\\\]+");
        var m = p.matcher(name.toString());
        var first = new AtomicBoolean(true);
        var replaced = m.replaceAll(matchResult -> {
            if (first.getAndSet(false) && hasMultipleRoots() && name.isAbsolute()) {
                return Matcher.quoteReplacement(matchResult.group());
            }

            return Matcher.quoteReplacement(makeSegmentCompatible(matchResult.group()));
        });
        return FilePath.of(replaced);
    }

    private String makeSegmentCompatible(String segment) {
        var r = makeFileSystemCompatible(segment);
        // Names like .. can come from remote systems and would allow navigating out of the target directory
        if (r.isEmpty() || r.chars().allMatch(c -> c == '.')) {
            return "_";
        }
        return r;
    }

    boolean isProbableFilePath(String s);

    String makeFileSystemCompatible(String name);

    String getUserHomeDirectory(ShellControl pc) throws Exception;

    String getFileSystemSeparator();

    boolean hasMultipleRoots();

    final class Windows implements OsFileSystem {

        public boolean isProbableFilePath(String s) {
            if (s.length() >= 2 && s.charAt(1) == ':') {
                return true;
            }

            // UNC paths as well as paths relative to the home or working directory
            return s.startsWith("\\\\")
                    || s.equals("~")
                    || s.matches("(~|\\.|\\.\\.)[\\\\/].*");
        }

        @Override
        public String makeFileSystemCompatible(String name) {
            var r = name.replaceAll("[<>:\"/\\\\|?*]", "_").replaceAll("\\p{C}", "");
            // Windows silently drops trailing dots and spaces
            return r.strip().replaceAll("[. ]+$", "");
        }

        @Override
        public String getUserHomeDirectory(ShellControl pc) throws Exception {
            var profile = pc.view().getEnvironmentVariable("USERPROFILE");
            if (profile.isPresent()) {
                return profile.get();
            }

            if (pc.isLocal()) {
                return AppSystemInfo.ofWindows().getUserHome().toString();
            }

            var name = pc.view().getEnvironmentVariable("USERNAME");
            if (name.isPresent()) {
                return "C:\\Users\\" + name.get();
            }

            return "C:\\Users\\User";
        }

        @Override
        public String getFileSystemSeparator() {
            return "\\";
        }

        @Override
        public boolean hasMultipleRoots() {
            return true;
        }
    }

    class Unix implements OsFileSystem {

        public boolean isProbableFilePath(String s) {
            // Also paths relative to the home or working directory
            return s.startsWith("/") || s.equals("~") || s.matches("(~|\\.|\\.\\.)/.*");
        }

        @Override
        public String makeFileSystemCompatible(String name) {
            // Technically the backslash is supported, but it causes all kinds of troubles, so we also exclude it
            return name.replaceAll("[/\\\\]", "_").replaceAll("\0", "");
        }

        @Override
        public String getUserHomeDirectory(ShellControl pc) throws Exception {
            var r = pc.view().getEnvironmentVariable("HOME");
            if (r.isEmpty()) {
                var user = pc.view().user();
                var eval = pc.command(CommandBuilder.of().add("eval", "echo").addLiteral("~" + user)).readStdoutIfPossible();
                if (eval.isPresent() && !eval.get().isBlank()) {
                    return eval.get();
                }

                if (user.equals("root")) {
                    return "/root";
                } else {
                    return "/home/" + user;
                }
            } else {
                return r.get();
            }
        }

        @Override
        public String getFileSystemSeparator() {
            return "/";
        }

        @Override
        public boolean hasMultipleRoots() {
            return false;
        }
    }

    final class MacOs implements OsFileSystem {

        public boolean isProbableFilePath(String s) {
            // Also paths relative to the home or working directory
            return s.startsWith("/") || s.equals("~") || s.matches("(~|\\.|\\.\\.)/.*");
        }

        @Override
        public String makeFileSystemCompatible(String name) {
            // Technically the backslash is supported, but it causes all kinds of troubles, so we also exclude it
            return name.replaceAll("[\\\\/:]", "_").replaceAll("\0", "");
        }

        @Override
        public String getUserHomeDirectory(ShellControl pc) throws Exception {
            return pc.view().getEnvironmentVariableOrThrow("HOME");
        }

        @Override
        public String getFileSystemSeparator() {
            return "/";
        }

        @Override
        public boolean hasMultipleRoots() {
            return false;
        }
    }
}
