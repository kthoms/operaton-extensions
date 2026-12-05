/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code gmail.send}: sends a plain-text or HTML message with
 * <a href="https://developers.google.com/gmail/api/reference/rest/v1/users.messages/send">
 * users.messages.send</a>. A service account has no mailbox: the account needs domain-wide
 * delegation and a {@code subject}, the user the mail is sent as. Stateless; thread-safe.
 */
final class GmailOperations {

    private static final int MAX_BODY_CHARS = 5_000_000;
    private static final int MAX_RECIPIENTS = 500;

    private final GoogleHttp http;
    private final String baseUrl;

    GmailOperations(GoogleHttp http, GoogleAccountConfig config) {
        this.http = http;
        this.baseUrl = config.getGmailBaseUrl();
    }

    /** POST {@code users/me/messages/send}; not idempotent. */
    Map<String, Object> send(Params p) {
        List<String> to = addresses(p, "to");
        if (to.isEmpty()) {
            throw new GoogleWorkspaceException(p.operation() + ": parameter 'to' needs at least one address");
        }
        String subject = p.required("subject");
        String body = p.required("body");
        if (body.length() > MAX_BODY_CHARS) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": the body has more than " + MAX_BODY_CHARS + " characters");
        }
        boolean html = p.bool("html", false);
        StringBuilder message = new StringBuilder();
        message.append("To: ").append(String.join(", ", to)).append("\r\n");
        List<String> cc = addresses(p, "cc");
        if (!cc.isEmpty()) {
            message.append("Cc: ").append(String.join(", ", cc)).append("\r\n");
        }
        List<String> bcc = addresses(p, "bcc");
        if (!bcc.isEmpty()) {
            message.append("Bcc: ").append(String.join(", ", bcc)).append("\r\n");
        }
        message.append("Subject: ").append(encodeHeader(p.operation(), subject)).append("\r\n");
        message.append("MIME-Version: 1.0\r\n");
        message.append("Content-Type: ")
                .append(html ? "text/html" : "text/plain")
                .append("; charset=UTF-8\r\n");
        message.append("Content-Transfer-Encoding: base64\r\n\r\n");
        message.append(new String(
                Base64.getMimeEncoder(76, new byte[] {'\r', '\n'}).encode(body.getBytes(StandardCharsets.UTF_8)),
                StandardCharsets.US_ASCII));
        String raw = Base64.getUrlEncoder().encodeToString(message.toString().getBytes(StandardCharsets.UTF_8));

        GoogleHttp.Response response = http.json(
                "POST",
                Urls.build(baseUrl, "/gmail/v1/users/me/messages/send", Map.of()),
                Json.write(Map.of("raw", raw)),
                false);
        Map<String, Object> sent = response.json();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", response.status());
        result.put("messageId", sent.get("id"));
        result.put("threadId", sent.get("threadId"));
        return result;
    }

    private static String word(CharSequence text) {
        return "=?UTF-8?B?"
                + Base64.getEncoder().encodeToString(text.toString().getBytes(StandardCharsets.UTF_8))
                + "?=";
    }

    private static List<String> addresses(Params p, String name) {
        List<String> list = p.strings(name);
        if (list.size() > MAX_RECIPIENTS) {
            throw new GoogleWorkspaceException(
                    p.operation() + ": parameter '" + name + "' has more than " + MAX_RECIPIENTS + " addresses");
        }
        list.forEach(address -> DriveOperations.singleAddress(p.operation(), name, address));
        return list;
    }

    /** Header text: ASCII as is, anything else as an RFC 2047 encoded word; line breaks are refused (header injection). */
    private static String encodeHeader(String operation, String value) {
        if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new GoogleWorkspaceException(operation + ": the subject must not contain line breaks");
        }
        if (value.chars().allMatch(c -> c >= 32 && c < 127)) {
            return value;
        }
        // RFC 2047: an encoded word is at most 75 characters, so cut the text into pieces of at most 45 bytes
        List<String> words = new ArrayList<>();
        StringBuilder piece = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < value.length(); ) {
            int codePoint = value.codePointAt(i);
            String character = new String(Character.toChars(codePoint));
            int size = character.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > 45) {
                words.add(word(piece));
                piece.setLength(0);
                bytes = 0;
            }
            piece.append(character);
            bytes += size;
            i += Character.charCount(codePoint);
        }
        words.add(word(piece));
        return String.join("\r\n ", words);
    }
}
