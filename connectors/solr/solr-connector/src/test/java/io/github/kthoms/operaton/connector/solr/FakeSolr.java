/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import com.sun.net.httpserver.HttpExchange;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import org.apache.solr.common.SolrDocument;
import org.apache.solr.common.SolrDocumentList;
import org.apache.solr.common.util.JavaBinCodec;
import org.apache.solr.common.util.NamedList;
import org.apache.solr.common.util.SimpleOrderedMap;

/** Answers in Solr's javabin format for the tests that need a server misbehaving on purpose. */
final class FakeSolr {

    private FakeSolr() {}

    /** A query answer with the documents, javabin encoded. */
    static byte[] queryAnswer(List<Map<String, Object>> documents) {
        return queryAnswer(documents, Map.of());
    }

    /** A query answer whose {@code responseHeader} has the extra entries, e.g. {@code partialResults=true}. */
    static byte[] queryAnswer(List<Map<String, Object>> documents, Map<String, Object> headerExtras) {
        SolrDocumentList list = new SolrDocumentList();
        list.setNumFound(documents.size());
        list.setStart(0);
        list.setNumFoundExact(true);
        for (Map<String, Object> fields : documents) {
            SolrDocument document = new SolrDocument();
            fields.forEach(document::setField);
            list.add(document);
        }
        NamedList<Object> header = new SimpleOrderedMap<>();
        header.add("status", 0);
        header.add("QTime", 1);
        headerExtras.forEach(header::add);
        NamedList<Object> answer = new SimpleOrderedMap<>();
        answer.add("responseHeader", header);
        answer.add("response", list);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (JavaBinCodec codec = new JavaBinCodec()) {
            codec.marshal(answer, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
        exchange.getRequestBody().readAllBytes();
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        if (body.length > 0) {
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }

    static void sendJavabin(HttpExchange exchange, byte[] body) throws IOException {
        send(exchange, 200, "application/octet-stream", body);
    }
}
