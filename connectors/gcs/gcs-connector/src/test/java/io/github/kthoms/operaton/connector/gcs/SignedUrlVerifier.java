/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Independent check of a Google Cloud Storage V4 signed URL: rebuilds the canonical request and the string to sign
 * from the URL (https://cloud.google.com/storage/docs/authentication/canonical-requests) and verifies the signature
 * with the public key, so a test proves the signature itself and not only the shape of the URL.
 */
final class SignedUrlVerifier {

    private SignedUrlVerifier() {}

    /** The query parameters of {@code url}, decoded. */
    static Map<String, String> query(String url) {
        Map<String, String> query = new LinkedHashMap<>();
        for (String pair : URI.create(url).getRawQuery().split("&")) {
            int eq = pair.indexOf('=');
            query.put(
                    URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return query;
    }

    /**
     * @param headers the request headers the URL requires beyond {@code host} (name to value)
     * @return whether the signature in the URL is valid for {@code method}, the path, the query and the headers
     */
    static boolean verify(String method, String url, Map<String, String> headers, PublicKey publicKey) {
        URI uri = URI.create(url);
        Map<String, String> query = query(url);
        String signature = query.get("X-Goog-Signature");
        if (signature == null) {
            return false;
        }
        TreeMap<String, String> canonicalQuery = new TreeMap<>();
        for (String pair : uri.getRawQuery().split("&")) {
            int eq = pair.indexOf('=');
            String name = pair.substring(0, eq);
            if (!URLDecoder.decode(name, StandardCharsets.UTF_8).equals("X-Goog-Signature")) {
                canonicalQuery.put(name, pair.substring(eq + 1));
            }
        }
        StringBuilder queryString = new StringBuilder();
        canonicalQuery.forEach((k, v) -> queryString
                .append(queryString.length() == 0 ? "" : "&")
                .append(k)
                .append('=')
                .append(v));
        TreeMap<String, String> signed = new TreeMap<>();
        signed.put("host", uri.getRawAuthority());
        headers.forEach((k, v) -> signed.put(k.toLowerCase(java.util.Locale.ROOT), v));
        StringBuilder canonicalHeaders = new StringBuilder();
        signed.forEach((k, v) ->
                canonicalHeaders.append(k).append(':').append(v.trim()).append('\n'));
        String signedHeaders = String.join(";", signed.keySet());
        if (!signedHeaders.equals(query.get("X-Goog-SignedHeaders"))) {
            return false;
        }
        String canonicalRequest = method + "\n" + uri.getRawPath() + "\n" + queryString + "\n" + canonicalHeaders + "\n"
                + signedHeaders + "\nUNSIGNED-PAYLOAD";
        String credential = query.get("X-Goog-Credential");
        String scope = credential.substring(credential.indexOf('/') + 1);
        String stringToSign =
                "GOOG4-RSA-SHA256\n" + query.get("X-Goog-Date") + "\n" + scope + "\n" + sha256Hex(canonicalRequest);
        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(publicKey);
            verifier.update(stringToSign.getBytes(StandardCharsets.UTF_8));
            return verifier.verify(HexFormat.of().parseHex(signature));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot verify the signature", e);
        }
    }

    private static String sha256Hex(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
