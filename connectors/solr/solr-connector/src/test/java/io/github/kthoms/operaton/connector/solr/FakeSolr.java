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
        return queryAnswer(documents, headerExtras, null, null);
    }

    /**
     * A query answer with a {@code facet_counts} section: {@code facetFields} (field to value to count) and
     * {@code facetQueries} (facet query text to count); a {@code null} map leaves that part out, both {@code null}
     * leave out {@code facet_counts} altogether.
     */
    static byte[] queryAnswer(
            List<Map<String, Object>> documents,
            Map<String, Object> headerExtras,
            Map<String, Map<String, Integer>> facetFields,
            Map<String, Integer> facetQueries) {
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
        if (facetFields != null || facetQueries != null) {
            NamedList<Object> counts = new SimpleOrderedMap<>();
            if (facetQueries != null) {
                NamedList<Object> queries = new SimpleOrderedMap<>();
                facetQueries.forEach(queries::add);
                counts.add("facet_queries", queries);
            }
            if (facetFields != null) {
                NamedList<Object> fields = new SimpleOrderedMap<>();
                facetFields.forEach((field, values) -> {
                    NamedList<Object> valueCounts = new NamedList<>();
                    values.forEach(valueCounts::add);
                    fields.add(field, valueCounts);
                });
                counts.add("facet_fields", fields);
            }
            answer.add("facet_counts", counts);
        }
        return marshal(answer);
    }

    /** Solr's answer to a refused request: {@code error} with the message and the code, javabin encoded. */
    static byte[] errorAnswer(int code, String message) {
        NamedList<Object> header = new SimpleOrderedMap<>();
        header.add("status", code);
        header.add("QTime", 1);
        NamedList<Object> error = new SimpleOrderedMap<>();
        error.add("metadata", new SimpleOrderedMap<>());
        error.add("msg", message);
        error.add("code", code);
        NamedList<Object> answer = new SimpleOrderedMap<>();
        answer.add("responseHeader", header);
        answer.add("error", error);
        return marshal(answer);
    }

    private static byte[] marshal(NamedList<Object> answer) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (JavaBinCodec codec = new JavaBinCodec()) {
            codec.marshal(answer, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    /** An answer of the given HTTP status with a javabin body (an error answer, usually). */
    static void sendJavabin(HttpExchange exchange, int status, byte[] body) throws IOException {
        send(exchange, status, "application/octet-stream", body);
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
