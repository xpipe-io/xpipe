package io.xpipe.app.beacon;

import io.xpipe.app.beacon.api.DaemonStatusExchange;
import io.xpipe.app.beacon.api.HandshakeExchange;
import io.xpipe.app.core.AppProperties;
import io.xpipe.app.ext.CliProvider;
import io.xpipe.app.util.JacksonMapper;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

public class BeaconClientAotTrain {

    // No daemon runs during the CLI training, and a failed connection would not train the response handling
    // A raw socket keeps the http server classes out of the CLI AOT cache
    public static void run() throws Exception {
        var authFile = AppProperties.get().getBeaconAuthFile();
        Files.createDirectories(authFile.getParent());
        Files.writeString(authFile, "aot");

        // A leftover auth file would prevent the beacon server of a later daemon from starting
        try (var server = new ServerSocket(0, 10, InetAddress.getLoopbackAddress())) {
            var thread = Thread.ofPlatform().daemon().start(() -> serve(server));
            CliProvider.get().execute(new String[] {"daemon", "status", "--port", String.valueOf(server.getLocalPort())});
            server.close();
            thread.join();
        } finally {
            Files.deleteIfExists(authFile);
        }

        // Other commands use different exchanges, which should not have to be loaded from the runtime image
        for (var beaconInterface : BeaconInterface.getAll()) {
            beaconInterface.getRequestClass().getDeclaredClasses();
            beaconInterface.getResponseClass().getDeclaredClasses();
        }
    }

    private static void serve(ServerSocket server) {
        while (!server.isClosed()) {
            try (var socket = server.accept()) {
                respond(socket);
            } catch (Exception ignored) {
            }
        }
    }

    private static void respond(Socket socket) throws IOException {
        var in = new BufferedInputStream(socket.getInputStream());
        var requestLine = readLine(in).split(" ");
        // The reachability check connects without sending a request
        if (requestLine.length < 2) {
            return;
        }

        var path = requestLine[1];
        var contentLength = 0;
        String line;
        while (!(line = readLine(in)).isEmpty()) {
            if (line.toLowerCase(Locale.ROOT).startsWith("content-length:")) {
                contentLength = Integer.parseInt(
                        line.substring("content-length:".length()).strip());
            }
        }
        in.readNBytes(contentLength);

        Object response =
                switch (path) {
                    case "/handshake" ->
                        HandshakeExchange.Response.builder().sessionToken("aot").build();
                    case "/daemon/status" ->
                        DaemonStatusExchange.Response.builder().mode("background").build();
                    default -> null;
                };
        var body = response != null
                ? JacksonMapper.getDefault().writeValueAsBytes(response)
                : "{}".getBytes(StandardCharsets.UTF_8);
        // Like the daemon, don't send a connection close header so that the connection pooling is also trained
        var header = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                + "\r\n\r\n";
        var out = socket.getOutputStream();
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        var line = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1 && b != '\n') {
            if (b != '\r') {
                line.write(b);
            }
        }
        return line.toString(StandardCharsets.US_ASCII);
    }
}
