/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import io.cloudevents.CloudEvent;
import io.cloudevents.core.builder.CloudEventBuilder;
import io.cloudevents.http.HttpMessageFactory;
import io.cloudevents.jackson.JsonFormat;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Test fixtures: events and the HTTP requests that carry them. */
final class Events {

    static final String TOKEN = "inbound-token";

    private Events() {}

    static CloudEventBuilder event(String id, String type, String subject, String json) {
        CloudEventBuilder builder = CloudEventBuilder.v1()
                .withId(id)
                .withType(type)
                .withSource(URI.create("/orders-service"))
                .withTime(OffsetDateTime.of(2026, 3, 1, 10, 0, 0, 0, ZoneOffset.UTC));
        if (subject != null) {
            builder.withSubject(subject);
        }
        if (json != null) {
            builder.withData("application/json", json.getBytes(StandardCharsets.UTF_8));
        }
        return builder;
    }

    static DeliveryRequest.Builder binary(CloudEvent event) {
        Map<String, String> headers = new LinkedHashMap<>();
        AtomicReference<byte[]> body = new AtomicReference<>();
        HttpMessageFactory.createWriter(headers::put, body::set).writeBinary(event);
        DeliveryRequest.Builder request = DeliveryRequest.builder();
        if (body.get() != null) {
            request.body(body.get());
        }
        headers.forEach(request::header);
        return request.header("Authorization", "Bearer " + TOKEN);
    }

    static DeliveryRequest.Builder structured(CloudEvent event) {
        Map<String, String> headers = new LinkedHashMap<>();
        AtomicReference<byte[]> body = new AtomicReference<>();
        HttpMessageFactory.createWriter(headers::put, body::set).writeStructured(event, JsonFormat.CONTENT_TYPE);
        DeliveryRequest.Builder request = DeliveryRequest.builder();
        if (body.get() != null) {
            request.body(body.get());
        }
        headers.forEach(request::header);
        return request.header("Authorization", "Bearer " + TOKEN);
    }
}
