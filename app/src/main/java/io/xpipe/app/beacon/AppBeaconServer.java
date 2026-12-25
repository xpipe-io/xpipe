package io.xpipe.app.beacon;

import io.xpipe.app.beacon.api.HandshakeExchange;
import io.xpipe.app.beacon.mcp.AppMcpServer;
import io.xpipe.app.core.AppLocalTemp;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.issue.ErrorEventFactory;
import io.xpipe.app.issue.TrackEvent;
import io.xpipe.app.prefs.AppPrefs;
import io.xpipe.app.util.DocumentationLink;
import io.xpipe.app.util.GlobalTimer;
import io.xpipe.app.util.OsType;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import lombok.Getter;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AppBeaconServer {

    private static AppBeaconServer INSTANCE;

    @Getter
    private final int port;

    private final Set<BeaconSession> sessions = new HashSet<>();

    @Getter
    private final AppBeaconCache cache = new AppBeaconCache();

    private boolean running;
    private ExecutorService executor;
    private HttpServer server;

    @Getter
    private String localAuthSecret;

    private FileChannel localLockFileChannel;
    private FileLock localLockFileLock;
    private Object localLockFileKey;
    private RandomAccessFile localAuthFileHandle;

    private AppBeaconServer(int port) {
        this.port = port;
    }

    public static boolean secretEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }

        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), actual.getBytes(StandardCharsets.UTF_8));
    }

    public static void init() {
        try {
            // We already queried the beacon port at this point, so this will always work
            INSTANCE = new AppBeaconServer(
                    AppProperties.get().queryEffectiveBeaconPort(false).orElseThrow());
            INSTANCE.initAuthSecret();
            INSTANCE.start();
            INSTANCE.testConnection();
            INSTANCE.scheduleAuthFileRefresh();
            TrackEvent.withInfo("Started http server")
                    .tag("port", INSTANCE.getPort())
                    .build()
                    .handle();
        } catch (Exception ex) {
            // Not terminal!
            // We can still continue without the running server
            // The instance is not set if the constructor itself failed
            var message = "Unable to start local http server"
                    + (INSTANCE != null ? " on port " + INSTANCE.getPort() : "");
            ErrorEventFactory.fromThrowable(message, ex)
                    .documentationLink(DocumentationLink.BEACON_PORT_BIND)
                    .build()
                    .handle();
        }
    }

    public static void reset() {
        if (INSTANCE != null) {
            INSTANCE.stop();
            INSTANCE.deleteAuthSecret();
            for (BeaconShellSession ss : INSTANCE.getCache().getShellSessions()) {
                try {
                    ss.getControl().close();
                } catch (Exception ex) {
                    ErrorEventFactory.fromThrowable(ex).omit().expected().handle();
                }
            }
            INSTANCE = null;
        }
    }

    public static AppBeaconServer get() {
        return INSTANCE;
    }

    public void addSession(BeaconSession session) {
        synchronized (sessions) {
            this.sessions.add(session);
        }
    }

    public Set<BeaconSession> getSessions() {
        synchronized (sessions) {
            return new HashSet<>(this.sessions);
        }
    }

    private void stop() {
        if (!running) {
            return;
        }

        running = false;
        server.stop(0);
        // All connections are closed at this point, so still running handlers can't respond anymore
        // They run on daemon threads and don't block the exit, so there is no need to wait for them
        executor.shutdown();
    }

    private void initAuthSecret() throws IOException {
        var file = AppProperties.get().getBeaconAuthFile();
        // Create and set temp dir permissions for Linux
        AppLocalTemp.getLocalTempDataDirectory();

        // Lock before creating the auth file, as other starting instances delete the auth file if the lock is free
        var lockFile = AppProperties.get().getBeaconLockFile();
        var channel = new RandomAccessFile(lockFile.toFile(), "rw").getChannel();
        var created = false;
        try {
            var lock = channel.tryLock();
            if (lock == null) {
                throw new IOException("Beacon lock file " + lockFile + " is held by another running instance");
            }

            var lockFileKey = getFileKey(lockFile);
            var id = UUID.randomUUID().toString();
            Files.createFile(file);
            created = true;
            writeAuthFile(file, id);
            localLockFileChannel = channel;
            localLockFileLock = lock;
            localLockFileKey = lockFileKey;
            localAuthSecret = id;
            holdAuthFile(file);
        } catch (Exception ex) {
            if (created) {
                Files.deleteIfExists(file);
            }
            // Closing the channel also releases the lock
            channel.close();
            throw ex;
        }
    }

    private static void writeAuthFile(Path file, String secret) throws IOException {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
        Files.writeString(file, secret);
    }

    // On Windows, other processes can't delete a file while it is opened without delete sharing. NIO channels allow
    // deletion, and a file lock would also prevent clients from reading the file
    private void holdAuthFile(Path file) {
        if (OsType.ofLocal() != OsType.WINDOWS) {
            return;
        }

        try {
            localAuthFileHandle = new RandomAccessFile(file.toFile(), "r");
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).omit().expected().handle();
        }
    }

    private void scheduleAuthFileRefresh() {
        GlobalTimer.scheduleUntil(Duration.ofMinutes(15), false, () -> {
            if (INSTANCE != this) {
                return true;
            }

            return !refreshAuthFile();
        });
    }

    // Temp cleaners like the macOS dirhelper delete files that haven't been accessed for a few days
    public synchronized boolean refreshAuthFile() {
        // Synchronized with the deletion to not recreate the file during shutdown
        if (!running) {
            return false;
        }

        refreshLockFile();

        var file = AppProperties.get().getBeaconAuthFile();
        try {
            if (Files.exists(file)) {
                var now = FileTime.from(Instant.now());
                Files.getFileAttributeView(file, BasicFileAttributeView.class).setTimes(now, now, null);
                return true;
            }

            Files.createFile(file);
            writeAuthFile(file, localAuthSecret);
            holdAuthFile(file);
            TrackEvent.withInfo("Recreated deleted beacon auth file")
                    .tag("file", file)
                    .build()
                    .handle();
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).omit().expected().handle();
        }
        return true;
    }

    // A lock on a deleted file doesn't apply to a new file at the same path. Other starting instances would then be able
    // to acquire the lock and delete our auth file
    private void refreshLockFile() {
        var lockFile = AppProperties.get().getBeaconLockFile();
        try {
            if (Files.exists(lockFile) && Objects.equals(getFileKey(lockFile), localLockFileKey)) {
                // On Linux and macOS, the lock is released when any other handle to the file is closed, which also
                // happens when setting the file times. Accessing it with the existing channel updates them as well
                localLockFileChannel.write(ByteBuffer.allocate(1), 0);
                localLockFileChannel.read(ByteBuffer.allocate(1), 0);
                return;
            }

            // The directory might have been deleted as well
            AppLocalTemp.getLocalTempDataDirectory();
            var channel = new RandomAccessFile(lockFile.toFile(), "rw").getChannel();
            try {
                var lock = channel.tryLock();
                if (lock == null) {
                    throw new IOException("Beacon lock file " + lockFile + " is held by another running instance");
                }

                var lockFileKey = getFileKey(lockFile);
                localLockFileChannel.close();
                localLockFileChannel = channel;
                localLockFileLock = lock;
                localLockFileKey = lockFileKey;
            } catch (Exception ex) {
                channel.close();
                throw ex;
            }
            TrackEvent.withInfo("Recreated deleted beacon lock file")
                    .tag("file", lockFile)
                    .build()
                    .handle();
        } catch (IOException e) {
            ErrorEventFactory.fromThrowable(e).omit().expected().handle();
        }
    }

    // This is null on Windows, where the lock file can't be deleted while it is opened
    private static Object getFileKey(Path file) throws IOException {
        return Files.readAttributes(file, BasicFileAttributes.class).fileKey();
    }

    private synchronized void deleteAuthSecret() {
        // The auth file might belong to another instance if we failed to initialize ours
        if (localAuthSecret == null) {
            return;
        }

        var file = AppProperties.get().getBeaconAuthFile();
        try {
            if (localAuthFileHandle != null) {
                localAuthFileHandle.close();
            }
            Files.deleteIfExists(file);
            if (localLockFileLock != null) {
                localLockFileLock.release();
            }
            if (localLockFileChannel != null) {
                localLockFileChannel.close();
            }
        } catch (IOException ignored) {
        }
    }

    private void testConnection() {
        var address = "127.0.0.1";
        var client = new BeaconClient(address, port);
        var method = BeaconAuthMethod.Local.builder().authFileContent(localAuthSecret).build();
        var info = BeaconClientInformation.Daemon.builder().build();

        try {
            client.performRequest(HandshakeExchange.Request.builder().client(info).auth(method).build(), 5);
        } catch (Exception ex) {
            if (AppProperties.get().isPrintBeaconMessages()) {
                ErrorEventFactory.fromThrowable(ex).description("Failed to connect to beacon server " + address + ":" + port)
                        .omit().expected().handle();
            }

            var msg = "Unable to connect to local running HTTP server on http://localhost:" + port +
                    ". Is something on your system interfering with HTTP connections or TCP sockets?";
            ErrorEventFactory.fromMessage(msg).handle();
        }
    }

    private void start() throws IOException {
        var threads = Thread.ofPlatform().daemon(true)
                .name("http handler ", 0)
                .factory();
        executor = Executors.newCachedThreadPool(threads);
        var external = AppPrefs.get().allowExternalApiRequests().get()
                || "true".equalsIgnoreCase(System.getenv("XPIPE_API_SERVER"));
        var addr = external
                ? Inet4Address.getByAddress(new byte[] {0, 0, 0, 0})
                : Inet4Address.getByAddress(new byte[] {0x7f, 0x00, 0x00, 0x01});
        server = HttpServer.create(new InetSocketAddress(addr, port), 10);
        BeaconInterface.getAll().forEach(beaconInterface -> {
            var handler = new BeaconRequestHandler<>(beaconInterface);
            HttpHandler httpHandler = exchange -> {
                if (!handleCorsHeaders(exchange)) {
                    handler.handle(exchange);
                }
            };
            server.createContext(beaconInterface.getPath(), httpHandler);
            for (String pathAlias : beaconInterface.getPathAliases()) {
                server.createContext(pathAlias, httpHandler);
            }
        });
        server.setExecutor(executor);

        server.createContext("/", exchange -> {
            if (!handleCorsHeaders(exchange)) {
                handleCatchAll(exchange);
            }
        });

        server.createContext("/mcp", exchange -> {
            if (!handleCorsHeaders(exchange)) {
                var mcpServer = AppMcpServer.get();
                if (mcpServer != null) {
                    mcpServer.handle(exchange);
                } else {
                    var body = "MCP server is not initialized yet".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(503, body.length);
                    try (var out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                    exchange.close();
                }
            }
        });

        server.start();
        running = true;
    }

    private boolean handleCorsHeaders(HttpExchange exchange) throws IOException {
        if (AppPrefs.get().enableHttpApi().get() || AppPrefs.get().enableMcpServer().get()) {
            exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
            // The Authorization header is not covered by the wildcard and has to be listed explicitly
            exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "*, Authorization");
            exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "*");
            // Browser clients can't read the MCP session id otherwise
            exchange.getResponseHeaders().add("Access-Control-Expose-Headers", "Mcp-Session-Id");
        }

        if (exchange.getRequestMethod().equals("OPTIONS")) {
            exchange.sendResponseHeaders(HttpURLConnection.HTTP_OK, -1);
            return true;
        } else {
            return false;
        }
    }

    private void handleCatchAll(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().add("Location", DocumentationLink.API.getLink());
        exchange.sendResponseHeaders(HttpURLConnection.HTTP_SEE_OTHER, -1);
        exchange.close();
    }
}
