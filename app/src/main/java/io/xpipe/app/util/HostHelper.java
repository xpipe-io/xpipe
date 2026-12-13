package io.xpipe.app.util;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Arrays;
import java.util.Optional;

public class HostHelper {

    private static int portCounter = 0;

    public static int randomPort() {
        var p = 40000 + portCounter;
        portCounter = (portCounter + 1) % 1000;
        return p;
    }

    public static boolean isPortAvailable(int port) {
        // SO_REUSEADDR has to be disabled, otherwise BSD-based systems like macOS allow binding to the wildcard address
        // while another server is bound to the same port on a specific address
        try (ServerSocket socket = new ServerSocket()) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress(port));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static int findRandomOpenPortOnAllLocalInterfaces() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            return randomPort();
        }
    }

    public static boolean isLocalhost(String host) {
        host = host.strip();
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }

        if (host.equals("127.0.0.1")) {
            return true;
        }

        if (host.equals("::1") || host.equals("[::1]")) {
            return true;
        }

        return false;
    }

    public static int compareAddresses(InetAddress adr1, InetAddress adr2) {
        byte[] ba1 = adr1.getAddress();
        byte[] ba2 = adr2.getAddress();
        if (ba1.length != ba2.length) {
            return Integer.compare(ba1.length, ba2.length);
        }
        return Arrays.compareUnsigned(ba1, ba2);
    }

    public static Optional<Inet4Address> parseIpv4(String host) {
        var potential = host.chars().allMatch(value -> Character.isDigit(value) || value == '.');
        if (!potential) {
            return Optional.empty();
        }

        Inet4Address inet4Address;
        try {
            inet4Address = Inet4Address.ofLiteral(host);
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }

        return Optional.of(inet4Address);
    }

    public static boolean isLocalNetworkAddress(String host) {
        Inet4Address inet4Address;
        try {
            inet4Address = Inet4Address.ofLiteral(host);
        } catch (IllegalArgumentException ignored) {
            return false;
        }

        return inet4Address.isSiteLocalAddress();
    }

    public static Optional<String> getEndpointAddressFromSubnet(String subnet) {
        if (subnet.endsWith("/32")) {
            return Optional.of(subnet.substring(0, subnet.length() - 3));
        }

        if (subnet.endsWith("/128")) {
            return Optional.of(subnet.substring(0, subnet.length() - 4));
        }

        return Optional.empty();
    }
}
