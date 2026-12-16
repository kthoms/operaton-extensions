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
import java.util.Map;

/**
 * Microsoft Teams: a Workflows (or legacy incoming) webhook that receives an Adaptive Card in a
 * {@code message} envelope. The webhook is bound to one channel, so a call cannot name another
 * channel or a thread.
 */
final class TeamsAdapter implements ChatAdapter {

    static final String CARD_VERSION = "1.4";

    private final ChatChannelConfig config;
    private final HttpTransport transport;

    TeamsAdapter(ChatChannelConfig config, HttpTransport transport) {
        this.config = config;
        this.transport = transport;
    }

    @Override
    public ChatResult send(ChatMessage message, String channel) {
        if (message.channel() != null) {
            throw new ChatException(
                    "A Teams webhook is bound to one channel: remove the 'channel' parameter of the call");
        }
        ChatAdapter.rejectThread(message, ChatProvider.TEAMS_WEBHOOK);
        if (message.color() != null) {
            throw new ChatException(
                    "Teams cards cannot use a custom color: set a severity (info, success, warning, error) instead");
        }
        HttpTransport.Response response =
                transport.post(URI.create(config.getWebhookUrl()), Map.of(), Json.write(render(message)));
        if (!response.successful()) {
            throw new ChatSendException(
                    "Teams rejected the message of " + transport.describe() + " with HTTP " + response.status() + ": "
                            + transport.quote(response.body()),
                    response.status(),
                    transport.quote(response.body()));
        }
        return new ChatResult(
                true,
                null,
                null,
                null,
                response.status(),
                ChatProvider.TEAMS_WEBHOOK.id(),
                ChatAdapter.bodyOrEmpty(response.body()));
    }

    /** The JSON document that is posted: a message with one Adaptive Card attachment. */
    static Map<String, Object> render(ChatMessage m) {
        List<Object> body = new ArrayList<>();
        String accent = accent(m.severity());
        if (m.title() != null) {
            Map<String, Object> title = new LinkedHashMap<>();
            title.put("type", "TextBlock");
            title.put("text", m.title());
            title.put("weight", "Bolder");
            title.put("size", "Medium");
            title.put("wrap", true);
            if (accent != null) {
                title.put("color", accent);
            }
            body.add(title);
        }
        List<Object> entities = new ArrayList<>();
        if (!m.mentions().isEmpty()) {
            List<String> tags = new ArrayList<>();
            for (String raw : m.mentions()) {
                Mention mention = Mention.parse(raw);
                String tag = "<at>" + mention.name() + "</at>";
                tags.add(tag);
                Map<String, Object> mentioned = new LinkedHashMap<>();
                mentioned.put("id", mention.id());
                mentioned.put("name", mention.name());
                Map<String, Object> entity = new LinkedHashMap<>();
                entity.put("type", "mention");
                entity.put("text", tag);
                entity.put("mentioned", mentioned);
                entities.add(entity);
            }
            body.add(textBlock(String.join(" ", tags)));
        }
        if (m.text() != null) {
            body.add(textBlock(m.text()));
        }
        if (!m.fields().isEmpty()) {
            List<Object> facts = new ArrayList<>();
            for (ChatField field : m.fields()) {
                Map<String, Object> fact = new LinkedHashMap<>();
                fact.put("title", field.title());
                fact.put("value", field.value());
                facts.add(fact);
            }
            Map<String, Object> factSet = new LinkedHashMap<>();
            factSet.put("type", "FactSet");
            factSet.put("facts", facts);
            body.add(factSet);
        }

        Map<String, Object> card = new LinkedHashMap<>();
        card.put("$schema", "http://adaptivecards.io/schemas/adaptive-card.json");
        card.put("type", "AdaptiveCard");
        card.put("version", CARD_VERSION);
        card.put("body", body);
        if (!m.links().isEmpty()) {
            List<Object> actions = new ArrayList<>();
            for (ChatLink link : m.links()) {
                Map<String, Object> action = new LinkedHashMap<>();
                action.put("type", "Action.OpenUrl");
                action.put("title", link.label());
                action.put("url", link.url());
                actions.add(action);
            }
            card.put("actions", actions);
        }
        Map<String, Object> msteams = new LinkedHashMap<>();
        if (!entities.isEmpty()) {
            msteams.put("entities", entities);
        }
        msteams.put("width", "Full");
        card.put("msteams", msteams);

        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("contentType", "application/vnd.microsoft.card.adaptive");
        attachment.put("contentUrl", null);
        attachment.put("content", card);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("type", "message");
        envelope.put("attachments", List.of(attachment));
        return envelope;
    }

    private static Map<String, Object> textBlock(String text) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("type", "TextBlock");
        block.put("text", text);
        block.put("wrap", true);
        return block;
    }

    private static String accent(Severity severity) {
        if (severity == null) {
            return null;
        }
        return switch (severity) {
            case INFO -> "Accent";
            case SUCCESS -> "Good";
            case WARNING -> "Warning";
            case ERROR -> "Attention";
        };
    }

    /** A Teams mention: {@code alice@example.com} or {@code Alice <alice@example.com>}; the id is the e-mail (UPN). */
    private record Mention(String id, String name) {
        static Mention parse(String raw) {
            String value = raw.trim();
            if (value.startsWith("@")) {
                value = value.substring(1).trim();
            }
            int open = value.lastIndexOf('<');
            if (open > 0 && value.endsWith(">")) {
                String id = value.substring(open + 1, value.length() - 1).trim();
                String name = value.substring(0, open).trim();
                if (!id.isEmpty() && !name.isEmpty()) {
                    return new Mention(id, name);
                }
            }
            return new Mention(value, value);
        }
    }
}
