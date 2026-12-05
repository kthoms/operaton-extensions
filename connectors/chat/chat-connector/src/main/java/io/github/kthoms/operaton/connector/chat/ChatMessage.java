/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The normalised message every provider renders to its native format. Immutable and thread-safe;
 * create it with {@link #builder()}.
 *
 * <p>At least one of {@code text}, {@code title} or a field is required. Which parts a provider can
 * show is documented in the README; a part a provider cannot express (a thread on a webhook, a
 * channel on a Teams webhook) makes the call fail instead of being dropped.
 */
public final class ChatMessage {

    private static final Pattern HEX_COLOR = Pattern.compile("#[0-9a-fA-F]{6}");

    private final String config;
    private final String channel;
    private final String text;
    private final TextFormat format;
    private final String title;
    private final Severity severity;
    private final String color;
    private final List<ChatLink> links;
    private final List<ChatField> fields;
    private final List<String> mentions;
    private final String threadId;
    private final boolean broadcast;

    private ChatMessage(Builder b) {
        this.config = b.config;
        this.channel = b.channel;
        this.text = b.text;
        this.format = b.format;
        this.title = b.title;
        this.severity = b.severity;
        this.color = b.color;
        this.links = List.copyOf(b.links);
        this.fields = List.copyOf(b.fields);
        this.mentions = List.copyOf(b.mentions);
        this.threadId = b.threadId;
        this.broadcast = b.broadcast;
    }

    /** A new builder. */
    public static Builder builder() {
        return new Builder();
    }

    /** The name of the channel configuration to use; {@code null} selects the default one. */
    public String config() {
        return config;
    }

    /** The target channel or room; {@code null} uses the configuration's {@code default-channel}. */
    public String channel() {
        return channel;
    }

    /** The message text; may be {@code null} when a title or fields are given. */
    public String text() {
        return text;
    }

    /** How {@link #text()} is interpreted; {@link TextFormat#MARKDOWN} unless set. */
    public TextFormat format() {
        return format;
    }

    /** The headline; may be {@code null}. */
    public String title() {
        return title;
    }

    /** The highlight; may be {@code null}. */
    public Severity severity() {
        return severity;
    }

    /** An explicit hex colour such as {@code #E01E5A}, overriding the severity's colour; may be {@code null}. */
    public String color() {
        return color;
    }

    /** The colour to draw: the explicit one, else the severity's, else {@code null}. */
    public String effectiveColor() {
        if (color != null) {
            return color;
        }
        return severity == null ? null : severity.color();
    }

    /** Links shown as buttons or links; never {@code null}. */
    public List<ChatLink> links() {
        return links;
    }

    /** Key/value rows; never {@code null}. */
    public List<ChatField> fields() {
        return fields;
    }

    /** People or groups to notify, as written in the process model; never {@code null}. */
    public List<String> mentions() {
        return mentions;
    }

    /** The id of the message to reply to ({@link ChatResult#threadId()} of an earlier call); may be {@code null}. */
    public String threadId() {
        return threadId;
    }

    /** Whether a thread reply is also shown in the channel (Slack {@code reply_broadcast}). */
    public boolean broadcast() {
        return broadcast;
    }

    /** Builder of {@link ChatMessage}; not thread-safe. */
    public static final class Builder {
        private String config;
        private String channel;
        private String text;
        private TextFormat format = TextFormat.MARKDOWN;
        private String title;
        private Severity severity;
        private String color;
        private final List<ChatLink> links = new ArrayList<>();
        private final List<ChatField> fields = new ArrayList<>();
        private final List<String> mentions = new ArrayList<>();
        private String threadId;
        private boolean broadcast;

        private Builder() {}

        /** The channel configuration name. */
        public Builder config(String config) {
            this.config = blankToNull(config);
            return this;
        }

        /** The channel or room. */
        public Builder channel(String channel) {
            this.channel = blankToNull(channel);
            return this;
        }

        /** The message text. */
        public Builder text(String text) {
            this.text = blankToNull(text);
            return this;
        }

        /** The text format. */
        public Builder format(TextFormat format) {
            this.format = format == null ? TextFormat.MARKDOWN : format;
            return this;
        }

        /** The headline. */
        public Builder title(String title) {
            this.title = blankToNull(title);
            return this;
        }

        /** The severity. */
        public Builder severity(Severity severity) {
            this.severity = severity;
            return this;
        }

        /** An explicit colour, {@code #RRGGBB}. */
        public Builder color(String color) {
            String value = blankToNull(color);
            if (value != null && !HEX_COLOR.matcher(value).matches()) {
                throw new ChatException("The color '" + value + "' is not a hex colour such as #E01E5A");
            }
            this.color = value;
            return this;
        }

        /** Adds a link. */
        public Builder link(String label, String url) {
            this.links.add(new ChatLink(label, url));
            return this;
        }

        /** Adds a link. */
        public Builder link(ChatLink link) {
            this.links.add(link);
            return this;
        }

        /** Adds a field. */
        public Builder field(String title, String value) {
            this.fields.add(new ChatField(title, value));
            return this;
        }

        /** Adds a field. */
        public Builder field(ChatField field) {
            this.fields.add(field);
            return this;
        }

        /** Adds a mention, for example {@code U0123ABC}, {@code @here}, {@code alice@example.com}. */
        public Builder mention(String mention) {
            String value = blankToNull(mention);
            if (value == null) {
                throw new ChatException("A mention must not be blank");
            }
            this.mentions.add(value);
            return this;
        }

        /** The message to reply to. */
        public Builder threadId(String threadId) {
            this.threadId = blankToNull(threadId);
            return this;
        }

        /** Whether a thread reply is also posted to the channel. */
        public Builder broadcast(boolean broadcast) {
            this.broadcast = broadcast;
            return this;
        }

        /**
         * Builds the message.
         *
         * @throws ChatException when there is neither text, title nor field
         */
        public ChatMessage build() {
            if (text == null && title == null && fields.isEmpty()) {
                throw new ChatException("A chat message needs at least one of text, title or fields");
            }
            if (broadcast && threadId == null) {
                throw new ChatException("broadcast only applies to a thread reply: set threadId as well");
            }
            return new ChatMessage(this);
        }

        private static String blankToNull(String value) {
            return value == null || value.isBlank() ? null : value.trim();
        }
    }
}
