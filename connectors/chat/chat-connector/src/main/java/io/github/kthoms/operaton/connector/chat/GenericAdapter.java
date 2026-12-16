/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import io.github.kthoms.operaton.connector.chat.internal.Json;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A generic JSON webhook: posts the normalised message as it is, for systems the other providers do
 * not cover (an internal gateway, a relay, a no-code tool). Threads are passed through as
 * {@code threadId}.
 */
final class GenericAdapter implements ChatAdapter {

    private final ChatChannelConfig config;
    private final HttpTransport transport;

    GenericAdapter(ChatChannelConfig config, HttpTransport transport) {
        this.config = config;
        this.transport = transport;
    }

    @Override
    public ChatResult send(ChatMessage message, String channel) {
        Map<String, String> headers = new LinkedHashMap<>(config.getHeaders());
        if (config.getToken() != null) {
            headers.put("Authorization", "Bearer " + config.getToken());
        }
        HttpTransport.Response response =
                transport.post(URI.create(config.getWebhookUrl()), headers, Json.write(render(message, channel)));
        if (!response.successful()) {
            throw new ChatSendException(
                    "The webhook of " + transport.describe() + " rejected the message with HTTP " + response.status()
                            + ": " + transport.quote(response.body()),
                    response.status(),
                    transport.quote(response.body()));
        }
        return new ChatResult(
                true,
                null,
                message.threadId(),
                channel,
                response.status(),
                ChatProvider.GENERIC_WEBHOOK.id(),
                ChatAdapter.bodyOrEmpty(response.body()));
    }

    /** The JSON document that is posted: only the parts that are set. */
    static Map<String, Object> render(ChatMessage m, String channel) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (channel != null) {
            out.put("channel", channel);
        }
        if (m.title() != null) {
            out.put("title", m.title());
        }
        if (m.text() != null) {
            out.put("text", m.text());
        }
        out.put("format", m.format().name().toLowerCase(Locale.ROOT));
        if (m.severity() != null) {
            out.put("severity", m.severity().id());
        }
        if (m.effectiveColor() != null) {
            out.put("color", m.effectiveColor());
        }
        if (m.threadId() != null) {
            out.put("threadId", m.threadId());
        }
        if (!m.mentions().isEmpty()) {
            out.put("mentions", m.mentions());
        }
        if (!m.fields().isEmpty()) {
            List<Object> fields = new ArrayList<>();
            for (ChatField field : m.fields()) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("title", field.title());
                f.put("value", field.value());
                fields.add(f);
            }
            out.put("fields", fields);
        }
        if (!m.links().isEmpty()) {
            List<Object> links = new ArrayList<>();
            for (ChatLink link : m.links()) {
                Map<String, Object> l = new LinkedHashMap<>();
                l.put("label", link.label());
                l.put("url", link.url());
                links.add(l);
            }
            out.put("links", links);
        }
        return out;
    }
}
