/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.inbound;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.cloudevents.CloudEvent;
import io.github.kthoms.operaton.connector.cloudevents.internal.JsonErrors;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;

/**
 * An inbound event with its data decoded on demand: the text of the data and, when the data is JSON, the parsed tree.
 * Not thread-safe; one instance serves one delivery.
 */
public final class ReceivedEvent {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final CloudEvent event;
    private String text;
    private boolean textRead;
    private JsonNode json;

    /** Wraps an event. */
    public ReceivedEvent(CloudEvent event) {
        this.event = Objects.requireNonNull(event, "event");
    }

    /** The event. */
    public CloudEvent event() {
        return event;
    }

    /** The data as UTF-8 text, {@code null} when the event has no data. */
    public String dataText() {
        if (!textRead) {
            text = event.getData() == null ? null : new String(event.getData().toBytes(), StandardCharsets.UTF_8);
            textRead = true;
        }
        return text;
    }

    /**
     * Whether the data is declared as JSON ({@code application/json} or {@code +json}); an event without a data
     * content type is taken as JSON, as the CloudEvents JSON format defines.
     */
    public boolean isJsonData() {
        String type = event.getDataContentType();
        if (type == null) {
            return true;
        }
        String lower = type.toLowerCase(Locale.ROOT);
        int semicolon = lower.indexOf(';');
        String media = (semicolon < 0 ? lower : lower.substring(0, semicolon)).trim();
        return media.equals("application/json") || media.endsWith("+json");
    }

    /**
     * The parsed JSON data.
     *
     * @throws RequestRejectedException 422 when there is no data, or it is not JSON
     */
    public JsonNode json() {
        if (json == null) {
            String data = dataText();
            if (data == null) {
                throw RequestRejectedException.unmappable("the event has no data, but the route's mapping reads it");
            }
            if (!isJsonData()) {
                throw RequestRejectedException.unmappable(
                        "the data of the event is %s, but the route's mapping reads JSON paths"
                                .formatted(event.getDataContentType()));
            }
            try {
                json = JSON.readTree(data);
            } catch (JsonProcessingException e) {
                // no cause: Jackson's exception carries a snippet of the input, in its message and its source
                throw RequestRejectedException.unmappable(
                        "the data of the event is not valid JSON: " + JsonErrors.describe(e));
            }
        }
        return json;
    }
}
