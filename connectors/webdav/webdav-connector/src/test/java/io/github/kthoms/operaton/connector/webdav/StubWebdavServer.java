/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * A scripted HTTP server on a loopback port for the answers a real server does not give on request:
 * hostile, oversized, stalled or malformed ones. It speaks the real protocol (the JDK's HTTP server);
 * what it answers is chosen per test. It records every request.
 */
final class StubWebdavServer implements AutoCloseable {

    /** One recorded request. */
    record Request(String method, String path, com.sun.net.httpserver.Headers headers) {}

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    StubWebdavServer(HttpHandler handler) {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot start the stub server", e);
        }
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", exchange -> {
            requests.add(new Request(
                    exchange.getRequestMethod(), exchange.getRequestURI().getPath(), exchange.getRequestHeaders()));
            try {
                handler.handle(exchange);
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    /** The loopback IP literal, so no opt-in for plain http is needed. */
    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/dav/";
    }

    int port() {
        return server.getAddress().getPort();
    }

    List<Request> requests() {
        return requests;
    }

    WebdavServer open(String name) {
        return new WebdavServer(name, config());
    }

    WebdavServerConfig config() {
        WebdavServerConfig config = new WebdavServerConfig();
        config.setBaseUrl(baseUrl());
        config.setUsername("stub-user");
        config.setPassword("stub-password-for-tests");
        return config;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (contentType != null) {
            exchange.getResponseHeaders().add("Content-Type", contentType);
        }
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    static void multistatus(HttpExchange exchange, String responses) throws IOException {
        respond(
                exchange,
                207,
                "application/xml; charset=utf-8",
                "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\">" + responses
                        + "</d:multistatus>");
    }

    static String collectionEntry(String href) {
        return "<d:response><d:href>" + href + "</d:href><d:propstat><d:prop><d:resourcetype><d:collection/>"
                + "</d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>";
    }

    /** A file entry without entity tag and modification time. */
    static String bareFileEntry(String href, long size) {
        return "<d:response><d:href>" + href + "</d:href><d:propstat><d:prop><d:resourcetype/>"
                + "<d:getcontentlength>" + size + "</d:getcontentlength></d:prop>"
                + "<d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>";
    }

    static String fileEntry(String href, long size) {
        return "<d:response><d:href>" + href + "</d:href><d:propstat><d:prop><d:resourcetype/>"
                + "<d:getcontentlength>" + size + "</d:getcontentlength>"
                + "<d:getlastmodified>Thu, 24 Dec 2026 10:00:00 GMT</d:getlastmodified>"
                + "<d:getetag>\"abc\"</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>"
                + "</d:response>";
    }
}
