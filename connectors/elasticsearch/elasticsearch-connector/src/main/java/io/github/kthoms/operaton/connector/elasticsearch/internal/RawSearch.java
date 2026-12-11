/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch.internal;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.json.JsonData;
import co.elastic.clients.transport.endpoints.SimpleEndpoint;
import java.io.IOException;
import java.util.Map;

/**
 * {@code POST /<index>/_search} through the transport of the Elasticsearch Java client, with the request body and the
 * answer as plain JSON. The client's typed {@code SearchRequest} parses the query DSL into its own model (and asks for
 * "typed keys", which prefix the names of aggregations); both are unwanted for a connector that hands the DSL of the
 * process model to the cluster as written and maps the answer to process variables. Connection handling, TLS,
 * authentication, the product check and the error mapping are still the client's.
 */
public final class RawSearch {

    /** A search request: the encoded path, the query parameters and the JSON body. */
    public record Request(String path, Map<String, String> params, JsonData body) {}

    private static final SimpleEndpoint<Request, JsonData> ENDPOINT = new SimpleEndpoint<>(
            "operaton.search.raw",
            request -> "POST",
            Request::path,
            request -> Map.of(),
            Request::params,
            request -> Map.of(),
            Request::body,
            JsonData._DESERIALIZER);

    private RawSearch() {}

    /**
     * @throws co.elastic.clients.elasticsearch._types.ElasticsearchException when Elasticsearch answers with an error
     * @throws IOException when the request cannot be sent or the answer cannot be read
     */
    public static JsonData execute(ElasticsearchClient client, Request request) throws IOException {
        return client._transport().performRequest(request, ENDPOINT, client._transportOptions());
    }
}
