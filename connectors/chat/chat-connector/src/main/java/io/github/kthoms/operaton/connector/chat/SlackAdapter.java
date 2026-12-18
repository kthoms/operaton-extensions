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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Slack: an incoming webhook or {@code chat.postMessage}. The message becomes Block Kit blocks (a
 * header, a mentions line, the text, field sections, link buttons); with a severity or colour the
 * blocks sit in an attachment, which is what draws the colour bar.
 */
final class SlackAdapter implements ChatAdapter {

    static final String DEFAULT_BASE_URL = "https://slack.com";
    private static final int MAX_FIELDS_PER_SECTION = 10;
    private static final int MAX_BUTTONS_PER_BLOCK = 25;

    private final ChatChannelConfig config;
    private final ChatProvider provider;
    private final HttpTransport transport;

    SlackAdapter(ChatChannelConfig config, ChatProvider provider, HttpTransport transport) {
        this.config = config;
        this.provider = provider;
        this.transport = transport;
    }

    @Override
    public ChatResult send(ChatMessage message, String channel) {
        boolean api = provider == ChatProvider.SLACK_API;
        if (api && channel == null) {
            throw new ChatException("No channel for " + transport.describe()
                    + ": set the 'channel' of the call or 'default-channel' of the configuration");
        }
        if (!api) {
            ChatAdapter.rejectThread(message, provider);
        }
        String body = requestBody(message, channel);
        if (!api) {
            HttpTransport.Response response = transport.post(URI.create(config.getWebhookUrl()), Map.of(), body);
            if (!response.successful()) {
                throw new ChatSendException(
                        "Slack rejected the message of " + transport.describe() + " with HTTP " + response.status()
                                + ": " + transport.quote(response.body()),
                        response.status(),
                        transport.quote(response.body()));
            }
            return new ChatResult(
                    true,
                    null,
                    null,
                    channel,
                    response.status(),
                    provider.id(),
                    ChatAdapter.bodyOrEmpty(response.body()));
        }
        String base = config.getBaseUrl() != null ? config.getBaseUrl() : DEFAULT_BASE_URL;
        HttpTransport.Response response = transport.post(
                URI.create(base + "/api/chat.postMessage"),
                Map.of("Authorization", "Bearer " + config.getToken()),
                body);
        if (!response.successful()) {
            throw new ChatSendException(
                    "Slack API call of " + transport.describe() + " failed with HTTP " + response.status() + ": "
                            + transport.quote(response.body()),
                    response.status(),
                    transport.quote(response.body()));
        }
        Map<String, Object> json;
        try {
            json = Json.readObject(response.body());
        } catch (ChatException e) {
            throw new ChatException(
                    "Slack API answer of " + transport.describe() + " is not a JSON object (HTTP " + response.status()
                            + ")",
                    e);
        }
        if (!Boolean.TRUE.equals(json.get("ok"))) {
            String error = String.valueOf(json.get("error"));
            throw new ChatSendException(
                    "Slack rejected the message of " + transport.describe() + " to channel '" + channel + "': " + error,
                    response.status(),
                    error);
        }
        String ts = text(json.get("ts"));
        if (ts == null) {
            throw new ChatException("Slack API answer of " + transport.describe() + " has ok:true but no ts");
        }
        String responseChannel = text(json.get("channel"));
        return new ChatResult(
                true,
                ts,
                message.threadId() != null ? message.threadId() : ts,
                responseChannel != null ? responseChannel : channel,
                response.status(),
                provider.id(),
                ChatAdapter.bodyOrEmpty(response.body()));
    }

    @Override
    public int requestBodyLength(ChatMessage message, String channel) {
        if (provider != ChatProvider.SLACK_API) {
            return ChatAdapter.super.requestBodyLength(message, channel);
        }
        return requestBody(message, channel).length();
    }

    private String requestBody(ChatMessage message, String channel) {
        return Json.write(render(message, config, channel));
    }

    /** The JSON document that is posted; deterministic (fixed key order), so it can be asserted exactly. */
    static Map<String, Object> render(ChatMessage m, ChatChannelConfig config, String channel) {
        boolean plain = m.format() == TextFormat.PLAIN;
        Map<String, Object> out = new LinkedHashMap<>();
        if (channel != null) {
            out.put("channel", channel);
        }
        if (m.threadId() != null) {
            out.put("thread_ts", m.threadId());
            if (m.broadcast()) {
                out.put("reply_broadcast", true);
            }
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
        if (plain) {
            out.put("mrkdwn", false);
        }
        String body = m.text() == null ? null : plain ? m.text() : toMrkdwn(m.text());
        List<String> mentions = m.mentions().stream().map(SlackAdapter::mention).toList();
        out.put("text", fallback(m, body, mentions));

        List<Object> blocks = new ArrayList<>();
        if (m.title() != null) {
            blocks.add(block("header", "text", textObject("plain_text", m.title())));
        }
        if (!mentions.isEmpty()) {
            blocks.add(block("section", "text", textObject("mrkdwn", String.join(" ", mentions))));
        }
        if (body != null) {
            blocks.add(block("section", "text", textObject(plain ? "plain_text" : "mrkdwn", body)));
        }
        List<ChatField> fields = m.fields();
        for (int from = 0; from < fields.size(); from += MAX_FIELDS_PER_SECTION) {
            List<Object> cells = new ArrayList<>();
            for (ChatField field : fields.subList(from, Math.min(from + MAX_FIELDS_PER_SECTION, fields.size()))) {
                String value = plain ? escape(field.value()) : toMrkdwn(field.value());
                cells.add(textObject("mrkdwn", "*" + escape(field.title()) + "*\n" + value));
            }
            blocks.add(block("section", "fields", cells));
        }
        List<ChatLink> links = m.links();
        int number = 0;
        for (int from = 0; from < links.size(); from += MAX_BUTTONS_PER_BLOCK) {
            List<Object> buttons = new ArrayList<>();
            for (ChatLink link : links.subList(from, Math.min(from + MAX_BUTTONS_PER_BLOCK, links.size()))) {
                Map<String, Object> button = new LinkedHashMap<>();
                button.put("type", "button");
                button.put("text", textObject("plain_text", link.label()));
                button.put("url", link.url());
                button.put("action_id", "link-" + (++number));
                buttons.add(button);
            }
            blocks.add(block("actions", "elements", buttons));
        }
        String color = m.effectiveColor();
        if (color != null) {
            Map<String, Object> attachment = new LinkedHashMap<>();
            attachment.put("color", color);
            attachment.put("blocks", blocks);
            out.put("attachments", List.of(attachment));
        } else {
            out.put("blocks", blocks);
        }
        return out;
    }

    private static String fallback(ChatMessage m, String body, List<String> mentions) {
        List<String> parts = new ArrayList<>();
        if (m.title() != null) {
            parts.add(m.title());
        }
        if (!mentions.isEmpty()) {
            parts.add(String.join(" ", mentions));
        }
        if (body != null) {
            parts.add(body);
        }
        if (parts.isEmpty()) {
            for (ChatField field : m.fields()) {
                parts.add(field.title() + ": " + field.value());
            }
        }
        return String.join("\n", parts);
    }

    private static Map<String, Object> block(String type, String key, Object value) {
        Map<String, Object> block = new LinkedHashMap<>();
        block.put("type", type);
        block.put(key, value);
        return block;
    }

    private static Map<String, Object> textObject(String type, String text) {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("type", type);
        object.put("text", text);
        return object;
    }

    private static final Pattern USER_ID = Pattern.compile("[UW][A-Z0-9]{2,}");
    private static final Pattern GROUP_ID = Pattern.compile("S[A-Z0-9]{2,}");

    /**
     * Turns a mention as written in the process model into Slack syntax: {@code U012ABC} and
     * {@code @U012ABC} become {@code <@U012ABC>}, {@code S012ABC} a user group, {@code here},
     * {@code channel} and {@code everyone} (with or without {@code @}) the special mentions; text
     * already in {@code <...>} form passes through, anything else is posted as typed.
     */
    static String mention(String raw) {
        String value = raw.trim();
        if (value.startsWith("<") && value.endsWith(">")) {
            return value;
        }
        String bare = value.startsWith("@") ? value.substring(1) : value;
        switch (bare.toLowerCase(Locale.ROOT)) {
            case "here", "channel", "everyone" -> {
                return "<!" + bare.toLowerCase(Locale.ROOT) + ">";
            }
            default -> {
                if (USER_ID.matcher(bare).matches()) {
                    return "<@" + bare + ">";
                }
                if (GROUP_ID.matcher(bare).matches()) {
                    return "<!subteam^" + bare + ">";
                }
                return value.startsWith("@") ? value : "@" + value;
            }
        }
    }

    private static final Pattern LINK = Pattern.compile("\\[([^\\]\\n]+)]\\((https?://[^)\\s]+)\\)");
    private static final Pattern BOLD_STARS = Pattern.compile("\\*\\*(.+?)\\*\\*");
    private static final Pattern BOLD_UNDERSCORES = Pattern.compile("(?<![A-Za-z0-9_])__(.+?)__(?![A-Za-z0-9_])");
    private static final Pattern STRIKE = Pattern.compile("~~(.+?)~~");
    private static final Pattern HEADING = Pattern.compile("(?m)^#{1,6}[ \\t]+(.+?)[ \\t]*$");
    private static final Pattern BULLET = Pattern.compile("(?m)^([ \\t]*)[-*+][ \\t]+");

    /**
     * Translates common Markdown to Slack's mrkdwn: {@code **bold**} and {@code __bold__} to {@code
     * *bold*}, {@code ~~strike~~} to {@code ~strike~}, {@code [label](url)} to {@code <url|label>},
     * headings to bold lines and list markers to bullets. Code spans and fenced code stay untouched;
     * Slack-native {@code <...>} tokens pass through.
     */
    static String toMrkdwn(String markdown) {
        StringBuilder out = new StringBuilder();
        String[] fences = markdown.split("```", -1);
        for (int i = 0; i < fences.length; i++) {
            if (i > 0) {
                out.append("```");
            }
            if (i % 2 == 1) {
                out.append(fences[i]);
                continue;
            }
            String[] spans = fences[i].split("`", -1);
            for (int j = 0; j < spans.length; j++) {
                if (j > 0) {
                    out.append('`');
                }
                // an even number of parts means an unmatched backtick: treat the tail as text
                boolean code = j % 2 == 1 && j < spans.length - 1;
                out.append(code ? spans[j] : convertText(spans[j]));
            }
        }
        return out.toString();
    }

    private static String convertText(String text) {
        String converted = HEADING.matcher(text).replaceAll(m -> Matcher.quoteReplacement("*" + m.group(1) + "*"));
        converted = BULLET.matcher(converted).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + "• "));
        converted = LINK.matcher(converted)
                .replaceAll(m -> Matcher.quoteReplacement("<" + m.group(2) + "|" + m.group(1) + ">"));
        converted = BOLD_STARS.matcher(converted).replaceAll(m -> Matcher.quoteReplacement("*" + m.group(1) + "*"));
        converted =
                BOLD_UNDERSCORES.matcher(converted).replaceAll(m -> Matcher.quoteReplacement("*" + m.group(1) + "*"));
        return STRIKE.matcher(converted).replaceAll(m -> Matcher.quoteReplacement("~" + m.group(1) + "~"));
    }

    /** Escapes the three characters Slack gives a meaning to in mrkdwn text. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String text(Object value) {
        return value == null || value.toString().isBlank() ? null : value.toString();
    }
}
