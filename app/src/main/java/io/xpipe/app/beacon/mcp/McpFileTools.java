package io.xpipe.app.beacon.mcp;

import io.xpipe.app.beacon.BeaconClientException;
import io.xpipe.app.fs.FileEntry;
import io.xpipe.app.fs.FileInfo;
import io.xpipe.app.fs.FileKind;
import io.xpipe.app.fs.LinkFileEntry;
import io.xpipe.app.fs.ShellFileSystem;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.process.CommandBuilder;
import io.xpipe.app.process.ShellControl;
import io.xpipe.app.process.ShellDialects;
import io.xpipe.app.storage.DataStorageQuery;
import io.xpipe.app.util.FailableSupplier;
import io.xpipe.app.util.FilePath;
import io.xpipe.app.util.HumanReadableFormat;
import io.xpipe.app.util.OsType;
import io.xpipe.app.util.StreamCharset;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class McpFileTools {

    public static McpServerFeatures.SyncToolSpecification readFile() throws IOException {
        return McpTools.tool("read_file.json", req -> {
            var sc = req.getShellControl("system", false);
            var path = req.getFilePath(sc, "path");
            var fs = new ShellFileSystem(sc);

            if (!fs.fileExists(path)) {
                // A directory is not a file, which would otherwise be reported as not existing
                if (fs.directoryExists(path)) {
                    throw new BeaconClientException(
                            "Path " + path + " is a directory, use the list_files tool to list its content");
                }
                throw new BeaconClientException("File " + path + " does not exist");
            }

            // A failed read would otherwise only show the error of the internal read command
            var d = sc.getShellDialect();
            var sh = d.isSourceCompatibleTo(ShellDialects.SH);
            if (sh && !sc.executeSimpleBooleanCommand("test -r " + d.fileArgument(path.toString()))) {
                throw new BeaconClientException("No permission to read " + path
                        + ". To read a file that requires sudo, run sudo cat with the run_command tool");
            }

            var unlimited = req.getOptionalBooleanArgument("unlimited").orElse(false);
            var maxSize = McpResults.MAX_LENGTH;
            byte[] b;
            if (sh && !unlimited) {
                // Closing the read of a whole file before its end would time out waiting for the read command to
                // finish, which kills the shell session. So only the allowed size is read, with a command that ends
                // by itself. This also works for pseudo files, which report a size of 0 but still have content
                b = sc.command(CommandBuilder.of()
                                .add("head", "-c", String.valueOf(maxSize + 1))
                                .addFile(path))
                        .readRawBytesOrThrow();
            } else {
                if (!unlimited && fs.getFileSize(path) > maxSize) {
                    throw new BeaconClientException(createFileTooLargeMessage(sc, path));
                }
                try (var in = fs.openInput(path)) {
                    b = in.readAllBytes();
                }
            }

            // A binary file would otherwise get hints for reading parts of a text file
            var charset = checkText(sc, path, b);
            if (!unlimited && b.length > maxSize) {
                throw new BeaconClientException(createFileTooLargeMessage(sc, path));
            }
            return McpResults.text(charset.read(new ByteArrayInputStream(b)));
        });
    }

    private static StreamCharset checkText(ShellControl sc, FilePath path, byte[] b) throws Exception {
        var charset = StreamCharset.detect(new ByteArrayInputStream(b));
        // Text files on Windows are often UTF-16 with a byte order mark, which contains null bytes like binary files
        if (!charset.hasByteOrderMark()) {
            for (var value : b) {
                if (value == 0) {
                    throw new BeaconClientException("File " + path + " is a binary file, so it can't be read as text. "
                            + "Inspect it with commands such as "
                            + (sc.getOsType() == OsType.WINDOWS ? "Format-Hex in PowerShell" : "file, xxd, or strings")
                            + " instead");
                }
            }
        }
        return charset;
    }

    // Fixed units instead of the localized format, which shows 32.8 KB on macOS and wouldn't match the tool description
    private static String createFileTooLargeMessage(ShellControl sc, FilePath path) {
        return "File " + path + " is larger than 32 KB, so it can't be read at once. "
                + "Read only the parts you need with commands such as " + McpResults.getFilterCommandExamples(sc)
                + " instead. If you are sure that you need the full content, set the unlimited option";
    }

    public static McpServerFeatures.SyncToolSpecification listFiles() throws IOException {
        return McpTools.tool("list_files.json", req -> {
            var sc = req.getShellControl("system", false);
            var path = req.getFilePath(sc, "path");
            var fs = new ShellFileSystem(sc);

            checkDirectory(fs, path);
            try (var stream = fs.listFiles(fs, path)) {
                return pathsResult(stream.toList());
            }
        });
    }

    public static McpServerFeatures.SyncToolSpecification findFile() throws IOException {
        return McpTools.tool("find_file.json", req -> {
            var pattern = req.getStringArgument("name");
            var recursive = req.getOptionalBooleanArgument("recursive").orElse(false);
            var sc = req.getShellControl("system", false);
            var path = req.getFilePath(sc, "path");
            var fs = new ShellFileSystem(sc);

            checkDirectory(fs, path);
            var regex = Pattern.compile(DataStorageQuery.toRegex(pattern));
            try (var stream = recursive ? fs.listFilesRecursively(fs, path).stream() : fs.listFiles(fs, path)) {
                return pathsResult(
                        stream.filter(e -> regex.matcher(e.getName()).matches()).toList());
            }
        });
    }

    private static McpSchema.CallToolResult pathsResult(List<FileEntry> entries) {
        var budget = McpResults.MAX_LENGTH;
        var paths = new ArrayList<String>();
        for (FileEntry e : entries) {
            var path = e.getPath().toString();
            budget -= path.length() + 4;
            if (budget < 0) {
                break;
            }

            paths.add(path);
        }

        var map = new LinkedHashMap<String, Object>();
        map.put("entries", paths);
        if (paths.size() < entries.size()) {
            map.put("omitted", entries.size() - paths.size());
            map.put(
                    "note",
                    "Narrow down the results with a pattern of the find_file tool, or list them with a command instead");
        }
        return McpResults.structured(map);
    }

    private static void checkDirectory(ShellFileSystem fs, FilePath path) throws Exception {
        if (fs.directoryExists(path)) {
            return;
        }

        // A file is not a directory, which would otherwise be reported as not existing
        if (fs.fileExists(path)) {
            throw new BeaconClientException("Path " + path + " is a file, not a directory");
        }
        throw new BeaconClientException("Directory " + path + " does not exist");
    }

    public static McpServerFeatures.SyncToolSpecification getFileInfo() throws IOException {
        return McpTools.tool("get_file_info.json", req -> {
            var sc = req.getShellControl("system", false);
            var path = req.getFilePath(sc, "path");
            var fs = new ShellFileSystem(sc);

            if (!fs.fileExists(path) && !fs.directoryExists(path)) {
                throw new BeaconClientException("Path " + path + " does not exist");
            }

            var e = fs.getFileInfo(fs, path)
                    .orElseThrow(() -> new BeaconClientException("Path " + path + " does not exist"));
            var map = new LinkedHashMap<String, Object>();
            map.put("path", e.getPath().toString());
            // The size of a link itself is only the length of its target path
            var size = e.resolved().getFileSizeLong();
            map.put("size", size.isPresent() ? size.getAsLong() : null);
            if (e instanceof LinkFileEntry link) {
                map.put("target", link.getTarget().getPath().toString());
            }
            if (e.getInfo() instanceof FileInfo.Unix u) {
                map.put("permissions", u.getPermissions());
                // The listing usually only contains the ids, so the names are looked up like in the file browser.
                // They are not known for every id, e.g. for users that are not in the passwd file
                map.put("user", u.getUser() != null ? u.getUser() : lookupName(() -> sc.view()
                        .getPasswdFile()
                        .getUsers()
                        .get(u.getUid())));
                map.put("uid", u.getUid());
                map.put("group", u.getGroup() != null ? u.getGroup() : lookupName(() -> sc.view()
                        .getGroupFile()
                        .getGroups()
                        .get(u.getGid())));
                map.put("gid", u.getGid());
            } else if (e.getInfo() instanceof FileInfo.Windows w) {
                map.put("attributes", w.getAttributes());
            }
            map.put("type", e.getKind().toString().toLowerCase(Locale.ROOT));
            map.put("date", e.getDate() != null ? e.getDate().toString() : null);
            map.entrySet().removeIf(me -> me.getValue() == null);
            return McpResults.structured(map);
        });
    }

    // A failed lookup only leaves out the name instead of failing the whole call
    private static String lookupName(FailableSupplier<String> lookup) {
        try {
            return lookup.get();
        } catch (Exception e) {
            ErrorEventFactory.fromThrowable(e).expected().omit().handle();
            return null;
        }
    }

    public static McpServerFeatures.SyncToolSpecification createFile() throws IOException {
        return McpTools.tool("create_file.json", req -> {
            var content = req.getRawRequest().arguments().get("content") != null
                    ? req.getStringArgument("content", true)
                    : null;
            var sc = req.getShellControl("system", true);
            var path = req.getFilePath(sc, "path");
            var fs = new ShellFileSystem(sc);

            if (fs.fileExists(path)) {
                throw new BeaconClientException("File " + path + " already exists");
            }

            if (fs.directoryExists(path)) {
                throw new BeaconClientException("A directory already exists at " + path);
            }

            checkParentDirectory(fs, path);
            fs.touch(path);

            if (content != null) {
                write(fs, path, content);
            }

            return McpResults.text("File created successfully");
        });
    }

    public static McpServerFeatures.SyncToolSpecification writeFile() throws IOException {
        return McpTools.tool("write_file.json", req -> {
            var content = req.getStringArgument("content", true);
            var sc = req.getShellControl("system", true);
            var path = req.getFilePath(sc, "path");
            var fs = new ShellFileSystem(sc);

            checkParentDirectory(fs, path);
            checkWritable(sc, fs, path);
            write(fs, path, content);
            return McpResults.text("File written successfully");
        });
    }

    private static void write(ShellFileSystem fs, FilePath path, String content) throws Exception {
        var b = content.getBytes(StandardCharsets.UTF_8);
        try (var out = fs.openOutput(path, b.length)) {
            out.write(b);
        }
    }

    // The error of a failed write doesn't tell how to write a file that requires elevation
    private static void checkWritable(ShellControl sc, ShellFileSystem fs, FilePath path) throws Exception {
        var d = sc.getShellDialect();
        if (sc.getOsType() == OsType.WINDOWS || !d.isSourceCompatibleTo(ShellDialects.SH)) {
            return;
        }

        var target = fs.fileExists(path) ? path : path.getParent();
        if (!sc.executeSimpleBooleanCommand("test -w " + d.fileArgument(target.toString()))) {
            throw new BeaconClientException("No permission to write " + path + ". To write a file that requires sudo, "
                    + "write it to a temporary file first and copy it to its destination with sudo cp");
        }
    }

    private static void checkParentDirectory(ShellFileSystem fs, FilePath path) throws Exception {
        var parent = path.getParent();
        if (!parent.equals(path) && !fs.directoryExists(parent)) {
            throw new BeaconClientException(
                    "Directory " + parent + " does not exist. Create it first with the create_directory tool");
        }
    }

    public static McpServerFeatures.SyncToolSpecification createDirectory() throws IOException {
        return McpTools.tool("create_directory.json", req -> {
            var sc = req.getShellControl("system", true);
            var path = req.getFilePath(sc, "path");
            var fs = new ShellFileSystem(sc);

            if (fs.directoryExists(path)) {
                throw new BeaconClientException("Directory " + path + " already exists");
            }

            if (fs.fileExists(path)) {
                throw new BeaconClientException("A file already exists at " + path);
            }

            fs.mkdirs(path);
            return McpResults.text("Directory created successfully");
        });
    }

    public static McpServerFeatures.SyncToolSpecification transferFile() throws IOException {
        return McpTools.tool("transfer_file.json", req -> {
            var sourceStore = req.getShellStoreRef(req.getStringArgument("source_system"), false);
            var targetStore = req.getShellStoreRef(req.getStringArgument("target_system"), true);
            var overwrite = req.getOptionalBooleanArgument("overwrite").orElse(false);
            var sourceControl = req.getShellControl(sourceStore);
            var targetControl = req.getShellControl(targetStore);
            var sourcePath = req.getFilePath(sourceControl, "source_path");
            var targetPath = req.getFilePath(targetControl, "target_path");
            var sourceFs = new ShellFileSystem(sourceControl);
            var targetFs = new ShellFileSystem(targetControl);

            var source = sourceFs.getFileInfo(sourceFs, sourcePath)
                    .orElseThrow(() -> new BeaconClientException("Path " + sourcePath + " does not exist"));
            if (source.resolved().getKind() != FileKind.FILE) {
                throw new BeaconClientException("Path " + sourcePath + " is not a file");
            }

            if (targetPath.isRoot() || targetFs.directoryExists(targetPath)) {
                throw new BeaconClientException(
                        "The target path " + targetPath + " is a directory, it must be the path of the copy");
            }
            if (!overwrite && targetFs.fileExists(targetPath)) {
                throw new BeaconClientException("A file already exists at " + targetPath);
            }

            checkParentDirectory(targetFs, targetPath);
            checkWritable(targetControl, targetFs, targetPath);

            var resolvedSourcePath = source.resolved().getPath();
            if (sourceStore.get().equals(targetStore.get())) {
                sourceFs.copy(resolvedSourcePath, targetPath);
            } else {
                // The target file is written with the exact size
                var size = sourceFs.getFileSize(resolvedSourcePath);
                var maxUnknownSize = 64 * 1024 * 1024;
                try (var in = sourceFs.openInput(resolvedSourcePath)) {
                    // Read the start before opening the target, so that a failed read doesn't overwrite it.
                    // Pseudo files report a size of 0 but still have content, which is read completely
                    var expectedStart = size == 0 ? maxUnknownSize + 1 : (int) Math.min(size, 8192);
                    var start = in.readNBytes(expectedStart);
                    if (size == 0) {
                        if (start.length > maxUnknownSize) {
                            throw new BeaconClientException("File " + sourcePath
                                    + " reports a size of 0 but is larger than "
                                    + HumanReadableFormat.byteCount(maxUnknownSize));
                        }
                        size = start.length;
                    } else if (start.length < expectedStart) {
                        // A failed read command ends the stream early, closing it throws the actual error
                        in.close();
                        throw new BeaconClientException(
                                "File " + sourcePath + " is shorter than its reported size of " + size + " bytes");
                    }

                    try (var out = targetFs.openOutput(targetPath, size)) {
                        out.write(start);
                        in.transferTo(out);
                    }
                }
            }

            return McpResults.text("Copied " + sourcePath + " to " + targetPath);
        });
    }
}
