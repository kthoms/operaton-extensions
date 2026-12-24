/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A TCP proxy in front of a real FTP server for a test: the control connection is relayed as it is, apart from the
 * port of a {@code 227} reply, which points at the proxy; a data connection is relayed, and while the last command the
 * client sent matches {@code trickleWhen} (for example {@code RETR} of one file) the server's bytes reach the client
 * one every 200 ms, so that no idle timeout ever fires and only a call deadline can end the transfer.
 */
public final class TricklingProxy implements AutoCloseable {

    private static final Pattern PASV = Pattern.compile("^227 .*\\((\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)\\).*");

    private final int targetPort;
    private final Predicate<String> trickleWhen;
    private final ServerSocket control;
    private final List<Socket> sockets = new CopyOnWriteArrayList<>();
    private final List<ServerSocket> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean trickling;
    private volatile boolean enabled = true;

    public TricklingProxy(int targetPort, Predicate<String> trickleWhen) throws IOException {
        this.targetPort = targetPort;
        this.trickleWhen = trickleWhen;
        this.control = new ServerSocket(0, 20, InetAddress.getLoopbackAddress());
        listeners.add(control);
        daemon("proxy-accept", () -> {
            while (!control.isClosed()) {
                Socket client = control.accept();
                sockets.add(client);
                daemon("proxy-control", () -> serve(client));
            }
        });
    }

    public int port() {
        return control.getLocalPort();
    }

    /** Whether commands that match are trickled; off, the proxy relays at full speed. */
    public void enable(boolean enabled) {
        this.enabled = enabled;
    }

    @FunctionalInterface
    private interface Task {
        void run() throws IOException, InterruptedException;
    }

    private void daemon(String name, Task task) {
        Thread thread = new Thread(
                () -> {
                    try {
                        task.run();
                    } catch (IOException | InterruptedException e) {
                        // a connection ended: closed by the client (the deadline), the server, or this proxy
                    }
                },
                name);
        thread.setDaemon(true);
        thread.start();
    }

    private void serve(Socket client) throws IOException {
        Socket upstream = new Socket(InetAddress.getLoopbackAddress(), targetPort);
        sockets.add(upstream);
        daemon("proxy-up", () -> {
            // client to server, line by line, to see which command is next
            BufferedReader in =
                    new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.ISO_8859_1));
            OutputStream out = upstream.getOutputStream();
            String line;
            while ((line = in.readLine()) != null) {
                trickling = enabled && trickleWhen.test(line);
                out.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            }
        });
        BufferedReader in =
                new BufferedReader(new InputStreamReader(upstream.getInputStream(), StandardCharsets.ISO_8859_1));
        OutputStream out = client.getOutputStream();
        String line;
        while ((line = in.readLine()) != null) {
            Matcher matcher = PASV.matcher(line);
            if (matcher.matches()) {
                int upstreamPort = Integer.parseInt(matcher.group(5)) * 256 + Integer.parseInt(matcher.group(6));
                int proxyPort = dataListener(upstreamPort);
                line = "227 Entering Passive Mode (127,0,0,1," + (proxyPort >> 8) + "," + (proxyPort & 0xff) + ")";
            }
            out.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }
    }

    private int dataListener(int upstreamPort) throws IOException {
        ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        listeners.add(listener);
        daemon("proxy-data", () -> {
            Socket client = listener.accept();
            sockets.add(client);
            Socket upstream = new Socket(InetAddress.getLoopbackAddress(), upstreamPort);
            sockets.add(upstream);
            daemon("proxy-data-up", () -> pump(client.getInputStream(), upstream.getOutputStream(), false));
            try {
                pump(upstream.getInputStream(), client.getOutputStream(), true);
            } finally {
                // the server ended the data connection: so does the client's end
                client.close();
                upstream.close();
            }
        });
        return listener.getLocalPort();
    }

    private void pump(InputStream from, OutputStream to, boolean mayTrickle) throws IOException, InterruptedException {
        byte[] buffer = new byte[4096];
        int count;
        while ((count = from.read(buffer)) != -1) {
            if (mayTrickle && trickling) {
                for (int i = 0; i < count; i++) {
                    to.write(buffer[i]);
                    to.flush();
                    Thread.sleep(200);
                }
            } else {
                to.write(buffer, 0, count);
                to.flush();
            }
        }
    }

    @Override
    public void close() throws IOException {
        for (ServerSocket listener : listeners) {
            listener.close();
        }
        for (Socket socket : sockets) {
            socket.close();
        }
    }
}
