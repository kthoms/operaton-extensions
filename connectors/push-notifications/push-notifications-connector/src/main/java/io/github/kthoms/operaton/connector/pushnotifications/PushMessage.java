/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * One provider-neutral notification for one or more device tokens. The constructor validates and copies its
 * arguments, so an instance is immutable.
 *
 * @param config the name of the provider configuration, or {@code null} to select by provider or default
 * @param provider {@code fcm} or {@code apns} to select the configuration by provider, or {@code null}
 * @param title the notification title, or {@code null}
 * @param body the notification text, required
 * @param data custom string data delivered with the notification
 * @param tokens the device tokens, 1 to {@value #MAX_TOKENS}, duplicates removed
 * @param collapseKey an optional key under which the provider keeps only the latest undelivered notification of a
 *     device (FCM {@code collapse_key} and {@code apns-collapse-id}, APNs {@code apns-collapse-id}), or {@code null}
 *     for none; 1 to {@value #MAX_COLLAPSE_KEY_LENGTH} visible ASCII characters
 */
public record PushMessage(
        String config,
        String provider,
        String title,
        String body,
        Map<String, String> data,
        List<String> tokens,
        String collapseKey) {

    /** The most device tokens of one call; every token is one provider request. */
    public static final int MAX_TOKENS = 500;

    /** The longest device token accepted (FCM tokens are about 160 characters, APNs tokens 64). */
    public static final int MAX_TOKEN_LENGTH = 4096;

    /** The most custom data entries. */
    public static final int MAX_DATA_ENTRIES = 100;

    private static final int MAX_TITLE_LENGTH = 1024;
    private static final int MAX_BODY_LENGTH = 4096;
    private static final int MAX_KEY_LENGTH = 128;

    /** The longest collapse key: the limit of APNs' {@code apns-collapse-id} (64 bytes). */
    public static final int MAX_COLLAPSE_KEY_LENGTH = 64;

    public PushMessage {
        if (body == null || body.isBlank()) {
            throw new PushNotificationsException("The push notification parameter 'body' is missing or blank");
        }
        if (body.length() > MAX_BODY_LENGTH) {
            throw new PushNotificationsException("The push notification 'body' has " + body.length()
                    + " characters, more than the limit of " + MAX_BODY_LENGTH);
        }
        if (title != null && title.length() > MAX_TITLE_LENGTH) {
            throw new PushNotificationsException("The push notification 'title' has " + title.length()
                    + " characters, more than the limit of " + MAX_TITLE_LENGTH);
        }
        if (collapseKey != null
                && (collapseKey.isEmpty()
                        || collapseKey.length() > MAX_COLLAPSE_KEY_LENGTH
                        || collapseKey.chars().anyMatch(c -> c <= ' ' || c >= 0x7f))) {
            throw new PushNotificationsException("The push notification 'collapseKey' must be 1 to "
                    + MAX_COLLAPSE_KEY_LENGTH + " visible ASCII characters without whitespace");
        }
        if (tokens == null || tokens.isEmpty()) {
            throw new PushNotificationsException("The push notification parameter 'tokens' is missing or empty");
        }
        LinkedHashSet<String> distinct = new LinkedHashSet<>();
        for (String token : tokens) {
            if (token == null || token.isBlank()) {
                throw new PushNotificationsException("The push notification 'tokens' contain a blank token");
            }
            String trimmed = token.trim();
            if (trimmed.length() > MAX_TOKEN_LENGTH || trimmed.chars().anyMatch(c -> c <= ' ' || c == 0x7f)) {
                throw new PushNotificationsException("The push notification 'tokens' contain a token that is longer"
                        + " than " + MAX_TOKEN_LENGTH + " characters or holds whitespace or control characters");
            }
            distinct.add(trimmed);
        }
        if (distinct.size() > MAX_TOKENS) {
            throw new PushNotificationsException("The push notification has " + distinct.size()
                    + " tokens, more than the limit of " + MAX_TOKENS + " per call; split them over several calls");
        }
        tokens = Collections.unmodifiableList(new ArrayList<>(distinct));
        Map<String, String> copy = new LinkedHashMap<>();
        if (data != null) {
            if (data.size() > MAX_DATA_ENTRIES) {
                throw new PushNotificationsException("The push notification 'data' has " + data.size()
                        + " entries, more than the limit of " + MAX_DATA_ENTRIES);
            }
            data.forEach((key, value) -> {
                if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
                    throw new PushNotificationsException(
                            "The keys of the push notification 'data' must be 1 to " + MAX_KEY_LENGTH + " characters");
                }
                if (value == null) {
                    throw new PushNotificationsException(
                            "The push notification data entry '" + key + "' has no value; remove it or give it one");
                }
                copy.put(key, value);
            });
        }
        data = Collections.unmodifiableMap(copy);
        config = config == null || config.isBlank() ? null : config.trim();
        provider = provider == null || provider.isBlank() ? null : provider.trim();
    }
}
