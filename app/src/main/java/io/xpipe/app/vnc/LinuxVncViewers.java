package io.xpipe.app.vnc;

import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.LocalShell;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

// Multiple VNC clients install a binary called vncviewer on Linux, so we have to figure out which one it is
final class LinuxVncViewers {

    private enum Kind {
        TIGER_VNC,
        TIGHT_VNC,
        OTHER
    }

    static Optional<Path> findTigerVnc() throws Exception {
        var debian = findProgram("xtigervncviewer");
        if (debian.isPresent()) {
            return debian;
        }

        return findProgram("vncviewer").filter(path -> classify(path) == Kind.TIGER_VNC);
    }

    static Optional<Path> findRealVnc() throws Exception {
        var viewer = findProgram("vncviewer").filter(path -> classify(path) == Kind.OTHER);
        if (viewer.isPresent()) {
            return viewer;
        }

        // RealVNC Connect 8 does not put any executable on the PATH
        var connect = Path.of("/usr/lib/rvncconnect/rvncconnect");
        return Files.isExecutable(connect) ? Optional.of(connect) : Optional.empty();
    }

    private static Optional<Path> findProgram(String name) throws Exception {
        return LocalShell.getShell().view().findProgram(name).map(filePath -> Path.of(filePath.toString()));
    }

    private static Kind classify(Path path) {
        Path real;
        try {
            real = path.toRealPath();
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
            return Kind.OTHER;
        }

        // Debian-based systems use an alternatives symlink to xtigervncviewer or xtightvncviewer
        var name = real.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.contains("tiger")) {
            return Kind.TIGER_VNC;
        }
        if (name.contains("tight")) {
            return Kind.TIGHT_VNC;
        }

        return scanProductName(real);
    }

    // Other distros ship a plain vncviewer binary, which contains its product name.
    // TigerVNC is a TightVNC fork and can also contain the TightVNC name, so a TigerVNC match takes precedence.
    // Wrapper scripts might only refer to TigerVNC in lower case, e.g. in a path
    private static Kind scanProductName(Path file) {
        try {
            var sc = LocalShell.getShell();
            if (sc.command(CommandBuilder.of().add("grep", "-q", "-i", "-F", "tigervnc").addFile(file))
                    .executeAndCheck()) {
                return Kind.TIGER_VNC;
            }

            if (sc.command(CommandBuilder.of().add("grep", "-q", "-F", "TightVNC").addFile(file))
                    .executeAndCheck()) {
                return Kind.TIGHT_VNC;
            }
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).omit().handle();
        }
        return Kind.OTHER;
    }
}
