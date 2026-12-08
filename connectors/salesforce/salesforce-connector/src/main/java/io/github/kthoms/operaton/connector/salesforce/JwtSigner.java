/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Signs the JWT assertion of the Salesforce OAuth 2.0 JWT bearer flow (RFC 7523): header {@code
 * {"alg":"RS256"}}, claims {@code iss} (consumer key), {@code sub} (username), {@code aud}
 * (authorization server) and {@code exp}; see
 * <a href="https://help.salesforce.com/s/articleView?id=sf.remoteaccess_oauth_jwt_flow.htm">OAuth 2.0
 * JWT Bearer Flow for Server-to-Server Integration</a>. Immutable and thread-safe; {@link
 * #toString()} shows no key material.
 */
final class JwtSigner {

    /** Lifetime of an assertion: Salesforce accepts only short-lived ones, two minutes stay well inside. */
    static final long ASSERTION_LIFETIME_SECONDS = 120;

    private static final String PEM_BEGIN = "-----BEGIN PRIVATE KEY-----";
    private static final String PEM_END = "-----END PRIVATE KEY-----";

    private final String issuer;
    private final String subject;
    private final String audience;
    private final PrivateKey privateKey;

    private JwtSigner(String issuer, String subject, String audience, PrivateKey privateKey) {
        this.issuer = issuer;
        this.subject = subject;
        this.audience = audience;
        this.privateKey = privateKey;
    }

    /**
     * Reads the key of a JWT bearer org configuration.
     *
     * @throws SalesforceException when the key cannot be read or is not an RSA PKCS#8 PEM key; the
     *     message names the problem, never the key
     */
    static JwtSigner of(String org, SalesforceOrgConfig config) {
        String where = "Salesforce org '" + org + "': ";
        String pem;
        if (config.getPrivateKeyPath() != null) {
            Path path = Path.of(config.getPrivateKeyPath());
            try {
                pem = Files.readString(path, StandardCharsets.US_ASCII);
            } catch (NoSuchFileException e) {
                throw new SalesforceException(where + "the private key file " + path + " does not exist", e);
            } catch (IOException e) {
                throw new SalesforceException(
                        where + "cannot read the private key file " + path + ": "
                                + e.getClass().getSimpleName(),
                        e);
            }
        } else {
            pem = config.getPrivateKey();
        }
        return new JwtSigner(
                config.getClientId(), config.getUsername(), config.effectiveAudience(), decode(where, pem));
    }

    private static PrivateKey decode(String where, String pem) {
        if (pem.contains("-----BEGIN RSA PRIVATE KEY-----")) {
            throw new SalesforceException(where + "the private key is PKCS#1 ('BEGIN RSA PRIVATE KEY'); convert it to"
                    + " PKCS#8 with: openssl pkcs8 -topk8 -nocrypt -in key.pem -out key-pkcs8.pem");
        }
        int begin = pem.indexOf(PEM_BEGIN);
        int end = pem.indexOf(PEM_END);
        if (begin < 0 || end < begin) {
            throw new SalesforceException(
                    where + "the private key is not an unencrypted PKCS#8 PEM ('-----BEGIN PRIVATE KEY-----')");
        }
        String base64 = pem.substring(begin + PEM_BEGIN.length(), end).replaceAll("\\s", "");
        try {
            byte[] der = Base64.getDecoder().decode(base64);
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        } catch (IllegalArgumentException | GeneralSecurityException e) {
            // the cause's message may point into the key: keep it out
            throw new SalesforceException(where + "the private key is not a valid RSA private key: "
                    + e.getClass().getSimpleName());
        }
    }

    /**
     * Builds the signed assertion.
     *
     * @param nowSeconds the current time in epoch seconds
     */
    String assertion(long nowSeconds) {
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", issuer);
        claims.put("sub", subject);
        claims.put("aud", audience);
        claims.put("exp", nowSeconds + ASSERTION_LIFETIME_SECONDS);
        String signingInput = base64Url(Json.write(header)) + "." + base64Url(Json.write(claims));
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(privateKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new SalesforceException(
                    "Cannot sign the JWT assertion: " + e.getClass().getSimpleName(), e);
        }
    }

    private static String base64Url(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String toString() {
        return "JwtSigner[key material hidden]";
    }
}
