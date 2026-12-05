/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A parsed service account key: the client email, the RSA private key and the token endpoint. It
 * signs the JWT assertion of the OAuth 2.0 service account flow, see
 * <a href="https://developers.google.com/identity/protocols/oauth2/service-account#httprest">Using
 * OAuth 2.0 for server to server applications</a>. Immutable and thread-safe; {@link #toString()}
 * shows no key material.
 */
final class ServiceAccountKey {

    private static final String DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";
    private static final String PEM_BEGIN = "-----BEGIN PRIVATE KEY-----";
    private static final String PEM_END = "-----END PRIVATE KEY-----";

    private final String clientEmail;
    private final String keyId;
    private final String tokenUri;
    private final PrivateKey privateKey;

    private ServiceAccountKey(String clientEmail, String keyId, String tokenUri, PrivateKey privateKey) {
        this.clientEmail = clientEmail;
        this.keyId = keyId;
        this.tokenUri = tokenUri;
        this.privateKey = privateKey;
    }

    /**
     * Parses the JSON of a service account key file.
     *
     * @param json the key file content
     * @param tokenUriOverride replaces the key's {@code token_uri}; may be {@code null}
     * @throws GoogleWorkspaceException when the JSON is not a usable service account key; the
     *     message names the problem, never the key
     */
    static ServiceAccountKey parse(String json, String tokenUriOverride) {
        Map<String, Object> document;
        try {
            document = Json.readObject(json);
        } catch (GoogleWorkspaceException e) {
            // the parser's position detail may point into the key: keep the cause out
            throw new GoogleWorkspaceException("The service account key is not valid JSON");
        }
        Object type = document.get("type");
        if (type != null && !"service_account".equals(type)) {
            throw new GoogleWorkspaceException(
                    "The key is not a service account key (its 'type' must be 'service_account')");
        }
        String email = text(document, "client_email");
        String pem = text(document, "private_key");
        String keyId = document.get("private_key_id") instanceof String id ? id : null;
        String tokenUri = tokenUriOverride != null
                ? tokenUriOverride
                : (document.get("token_uri") instanceof String uri && !uri.isBlank() ? uri : DEFAULT_TOKEN_URI);
        return new ServiceAccountKey(email, keyId, tokenUri, decode(pem));
    }

    private static String text(Map<String, Object> document, String field) {
        Object value = document.get(field);
        if (!(value instanceof String text) || text.isBlank()) {
            throw new GoogleWorkspaceException("The service account key has no '" + field + "'");
        }
        return text;
    }

    private static PrivateKey decode(String pem) {
        int begin = pem.indexOf(PEM_BEGIN);
        int end = pem.indexOf(PEM_END);
        if (begin < 0 || end < begin) {
            throw new GoogleWorkspaceException(
                    "The service account key's 'private_key' is not a PKCS#8 PEM ('-----BEGIN PRIVATE KEY-----')");
        }
        String base64 = pem.substring(begin + PEM_BEGIN.length(), end).replaceAll("\\s", "");
        try {
            byte[] der = Base64.getDecoder().decode(base64);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            throw new GoogleWorkspaceException(
                    "The service account key's 'private_key' is not a valid RSA private key: "
                            + e.getClass().getSimpleName());
        }
    }

    String clientEmail() {
        return clientEmail;
    }

    String tokenUri() {
        return tokenUri;
    }

    /**
     * Builds the signed JWT assertion.
     *
     * @param scopes the requested scopes
     * @param subject the user to impersonate, or {@code null}
     * @param issuedAtSeconds {@code iat} in epoch seconds; the token is valid for one hour
     */
    String assertion(List<String> scopes, String subject, long issuedAtSeconds) {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        if (keyId != null) {
            header.put("kid", keyId);
        }
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", clientEmail);
        if (subject != null) {
            claims.put("sub", subject);
        }
        claims.put("scope", String.join(" ", scopes));
        claims.put("aud", tokenUri);
        claims.put("iat", issuedAtSeconds);
        claims.put("exp", issuedAtSeconds + 3600);
        String signingInput = base64Url(Json.write(header)) + "." + base64Url(Json.write(claims));
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new GoogleWorkspaceException(
                    "Cannot sign the token assertion with the key of " + clientEmail + ": "
                            + e.getClass().getSimpleName(),
                    e);
        }
    }

    private static String base64Url(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String toString() {
        return "ServiceAccountKey[" + clientEmail + ", key material hidden]";
    }
}
