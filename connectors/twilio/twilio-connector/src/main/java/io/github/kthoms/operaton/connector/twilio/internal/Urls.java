/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.internal;

import io.github.kthoms.operaton.connector.twilio.TwilioException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.Set;

/** URL checks shared by the configuration and the call parameters. Messages never quote the URL. Not API. */
public final class Urls {

    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    private Urls() {}

    /**
     * Parses an absolute http(s) URL.
     *
     * @param where the message prefix, for example {@code "Twilio account 'x': "}
     * @throws TwilioException when it is none; the message has the name of the property and the error position only,
     *     because the URL may carry credentials
     */
    public static URI checkAbsoluteHttp(String where, String property, String value) {
        URI uri;
        try {
            uri = new URI(value.strip());
        } catch (URISyntaxException e) {
            throw new TwilioException(
                    where + property + " is not a valid URL (syntax error at position " + e.getIndex() + ")");
        }
        String scheme = uri.getScheme();
        if (scheme == null
                || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http"))
                || uri.getHost() == null) {
            throw new TwilioException(where + property + " must be an absolute http(s) URL");
        }
        return uri;
    }

    /** Refuses plain http unless the host is loopback. */
    public static void requireHttpsOrLoopback(String where, String property, URI uri, String why) {
        boolean https = "https".equalsIgnoreCase(uri.getScheme());
        if (!https && !LOOPBACK.contains(uri.getHost().toLowerCase(Locale.ROOT))) {
            throw new TwilioException(where + property + " must use https: " + why);
        }
    }

    /**
     * A URL Twilio will call back: https, or plain http for a loopback host (a local stub). User information
     * ({@code https://user:secret@host/path}) is how Twilio sends HTTP Basic credentials and is therefore allowed,
     * over https only.
     *
     * @return the stripped URL
     */
    public static String checkCallback(String where, String property, String value) {
        URI uri = checkAbsoluteHttp(where, property, value);
        requireHttpsOrLoopback(where, property, uri, "the delivery status goes to this URL, and it may carry a secret");
        return value.strip();
    }
}
