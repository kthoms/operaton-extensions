/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import java.net.URI;

/**
 * A link rendered as a button (Slack, Teams) or a Markdown link (Mattermost, generic).
 *
 * @param label the visible text
 * @param url an absolute http or https URL
 */
public record ChatLink(String label, String url) {

    /** Validates both parts. */
    public ChatLink {
        if (label == null || label.isBlank()) {
            throw new ChatException("A link needs a non-blank label");
        }
        if (url == null || url.isBlank()) {
            throw new ChatException("The link '" + label + "' needs a url");
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new ChatException("The url of link '" + label + "' is not a valid URL", e);
        }
        if (uri.getHost() == null || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
            throw new ChatException("The url of link '" + label + "' must be an absolute http or https URL");
        }
        label = label.trim();
        url = url.trim();
    }
}
