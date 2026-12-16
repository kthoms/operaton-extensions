/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import io.github.kthoms.operaton.connector.chat.internal.Json;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Mattermost: an incoming webhook or the REST API v4 ({@code POST /api/v4/posts}). The text, title,
 * colour, fields and links become one message attachment; mentions stay in the message text so
 * they notify.
 */
final class MattermostAdapter implements ChatAdapter {

    private static final int ID_LENGTH = 26;
    private static final Pattern CHANNEL_ID = Pattern.compile("[a-z0-9]{" + ID_LENGTH + "}");

    private final ChatChannelConfig config;
    private final ChatProvider provider;
    private final HttpTransport transport;
    private final Map<String, String> channelIds = new ConcurrentHashMap<>();

    MattermostAdapter(ChatChannelConfig config, ChatProvider provider, HttpTransport transport) {
        this.config = config;
        this.provider = provider;
        this.transport = transport;
    }

    @Override
    public ChatResult send(ChatMessage message, String channel) {
        return provider == ChatProvider.MATTERMOST_API ? sendApi(message, channel) : sendWebhook(message, channel);
    }

    private ChatResult sendWebhook(ChatMessage message, String channel) {
        ChatAdapter.rejectThread(message, provider);
        String body = Json.write(renderWebhook(message, config, channel));
        HttpTransport.Response response = transport.post(URI.create(config.getWebhookUrl()), Map.of(), body);
        if (!response.successful()) {
            throw new ChatSendException(
                    "Mattermost rejected the message of " + transport.describe() + " with HTTP " + response.status()
                            + ": " + transport.quote(response.body()),
                    response.status(),
                    transport.quote(response.body()));
        }
        return new ChatResult(
                true, null, null, channel, response.status(), provider.id(), ChatAdapter.bodyOrEmpty(response.body()));
    }

    private ChatResult sendApi(ChatMessage message, String channel) {
        if (channel == null) {
            throw new ChatException("No channel for " + transport.describe()
                    + ": set the 'channel' of the call or 'default-channel' of the configuration");
        }
        Map<String, String> auth = Map.of("Authorization", "Bearer " + config.getToken());
        String channelId = resolveChannelId(channel, auth);
        String body = apiBody(message, channelId);
        HttpTransport.Response response = transport.post(URI.create(config.getBaseUrl() + "/api/v4/posts"), auth, body);
        if (!response.successful()) {
            throw apiFailure("post a message", response);
        }
        Map<String, Object> json;
        try {
            json = Json.readObject(response.body());
        } catch (ChatException e) {
            throw new ChatException(
                    "Mattermost answer of " + transport.describe() + " is not a JSON object (HTTP " + response.status()
                            + ")",
                    e);
        }
        String id = text(json.get("id"));
        if (id == null) {
            throw new ChatException("Mattermost answer of " + transport.describe() + " has no post id");
        }
        String root = text(json.get("root_id"));
        String responseChannel = text(json.get("channel_id"));
        return new ChatResult(
                true,
                id,
                root != null ? root : id,
                responseChannel != null ? responseChannel : channelId,
                response.status(),
                provider.id(),
                ChatAdapter.bodyOrEmpty(response.body()));
    }

    /**
     * The length of the body of {@code POST /api/v4/posts}. A channel given by name is resolved to its id by a request
     * before the post, so the id is not known yet: a Mattermost id is {@value #ID_LENGTH} characters (the form this
     * adapter accepts as an id), which stands in for it.
     */
    @Override
    public int requestBodyLength(ChatMessage message, String channel) {
        if (provider != ChatProvider.MATTERMOST_API) {
            return ChatAdapter.super.requestBodyLength(message, channel);
        }
        String channelId = channel != null && CHANNEL_ID.matcher(channel).matches() ? channel : "x".repeat(ID_LENGTH);
        return apiBody(message, channelId).length();
    }

    private static String apiBody(ChatMessage message, String channelId) {
        return Json.write(renderApi(message, channelId));
    }

    private String resolveChannelId(String channel, Map<String, String> auth) {
        if (CHANNEL_ID.matcher(channel).matches()) {
            return channel;
        }
        if (config.getTeam() == null) {
            throw new ChatException("The channel of " + transport.describe()
                    + " is not a Mattermost channel id (26 characters): use the id, or set 'team' in the configuration"
                    + " to address channels by their URL name");
        }
        String cached = channelIds.get(channel);
        if (cached != null) {
            return cached;
        }
        URI uri = URI.create(config.getBaseUrl() + "/api/v4/teams/name/" + encode("team", config.getTeam())
                + "/channels/name/" + encode("channel", channel));
        HttpTransport.Response response = transport.get(uri, auth);
        if (!response.successful()) {
            throw apiFailure("look up the channel by name in team '" + config.getTeam() + "'", response);
        }
        String id;
        try {
            id = text(Json.readObject(response.body()).get("id"));
        } catch (ChatException e) {
            throw new ChatException(
                    "Mattermost channel lookup answer of " + transport.describe() + " is not a JSON object", e);
        }
        if (id == null) {
            throw new ChatException("Mattermost channel lookup by name returned no id");
        }
        channelIds.put(channel, id);
        return id;
    }

    private ChatSendException apiFailure(String action, HttpTransport.Response response) {
        String detail = transport.quote(response.body());
        String providerError = null;
        try {
            Map<String, Object> json = Json.readObject(response.body());
            providerError = text(json.get("id"));
            String message = text(json.get("message"));
            detail = transport.quote(message != null ? message : response.body());
        } catch (ChatException notJson) {
            // the quoted raw body above is the detail
            providerError = null;
        }
        return new ChatSendException(
                "Mattermost API call of " + transport.describe() + " to " + action + " failed with HTTP "
                        + response.status() + ": " + detail,
                response.status(),
                providerError != null ? providerError : detail);
    }

    /**
     * Percent-encodes one URL path segment. URLEncoder leaves '.' alone, and a segment of '.' or '..' would be
     * normalised away by proxies and servers (RFC 3986 section 5.2.4), addressing a parent resource, so it is refused.
     */
    static String encode(String parameter, String segment) {
        if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
            throw new ChatException("The Mattermost " + parameter
                    + " must not be empty, '.' or '..': it becomes a segment of the request path");
        }
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** The webhook payload; deterministic (fixed key order). */
    static Map<String, Object> renderWebhook(ChatMessage m, ChatChannelConfig config, String channel) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (channel != null) {
            out.put("channel", channel);
        }
        if (config.getUsername() != null) {
            out.put("username", config.getUsername());
        }
        if (config.getIconEmoji() != null) {
            out.put("icon_emoji", config.getIconEmoji());
        }
        if (config.getIconUrl() != null) {
            out.put("icon_url", config.getIconUrl());
        }
        Rendered rendered = rendered(m);
        if (!rendered.text().isEmpty()) {
            out.put("text", rendered.text());
        }
        if (!rendered.attachments().isEmpty()) {
            out.put("attachments", rendered.attachments());
        }
        return out;
    }

    /** The {@code POST /api/v4/posts} body; deterministic (fixed key order). */
    static Map<String, Object> renderApi(ChatMessage m, String channelId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("channel_id", channelId);
        Rendered rendered = rendered(m);
        out.put("message", rendered.text());
        if (m.threadId() != null) {
            out.put("root_id", m.threadId());
        }
        if (!rendered.attachments().isEmpty()) {
            Map<String, Object> props = new LinkedHashMap<>();
            props.put("attachments", rendered.attachments());
            out.put("props", props);
        }
        return out;
    }

    private record Rendered(String text, List<Object> attachments) {}

    private static Rendered rendered(ChatMessage m) {
        String mentions = m.mentions().stream().map(MattermostAdapter::mention).collect(Collectors.joining(" "));
        boolean attach = m.title() != null
                || m.effectiveColor() != null
                || !m.fields().isEmpty()
                || !m.links().isEmpty();
        if (!attach) {
            String text = mentions.isEmpty() ? m.text() : m.text() == null ? mentions : mentions + " " + m.text();
            return new Rendered(text == null ? "" : text, List.of());
        }
        StringBuilder text = new StringBuilder();
        if (m.text() != null) {
            text.append(m.text());
        }
        if (!m.links().isEmpty()) {
            if (text.length() > 0) {
                text.append("\n\n");
            }
            text.append(m.links().stream()
                    .map(l -> "[" + l.label() + "](" + l.url() + ")")
                    .collect(Collectors.joining(" | ")));
        }
        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("fallback", fallback(m));
        if (m.effectiveColor() != null) {
            attachment.put("color", m.effectiveColor());
        }
        if (m.title() != null) {
            attachment.put("title", m.title());
        }
        if (text.length() > 0) {
            attachment.put("text", text.toString());
        }
        if (!m.fields().isEmpty()) {
            List<Object> fields = new ArrayList<>();
            for (ChatField field : m.fields()) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("short", field.shortField());
                f.put("title", field.title());
                f.put("value", field.value());
                fields.add(f);
            }
            attachment.put("fields", fields);
        }
        return new Rendered(mentions, List.of(attachment));
    }

    private static String fallback(ChatMessage m) {
        List<String> parts = new ArrayList<>();
        if (m.title() != null) {
            parts.add(m.title());
        }
        if (m.text() != null) {
            parts.add(m.text());
        }
        if (parts.isEmpty()) {
            for (ChatField field : m.fields()) {
                parts.add(field.title() + ": " + field.value());
            }
        }
        return String.join(": ", parts);
    }

    /** {@code alice} and {@code @alice} become {@code @alice}; {@code @here}, {@code @channel} and {@code @all} work the same. */
    static String mention(String raw) {
        String value = raw.trim();
        return value.startsWith("@") ? value : "@" + value;
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
