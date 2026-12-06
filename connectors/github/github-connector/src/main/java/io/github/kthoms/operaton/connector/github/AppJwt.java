/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.github;

import io.github.kthoms.operaton.connector.github.internal.Json;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The JSON Web Token a GitHub App authenticates with to request an installation token: RS256, issued
 * one minute in the past to absorb clock drift and valid for nine minutes (GitHub accepts at most ten).
 * https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/generating-a-json-web-token-jwt-for-a-github-app
 */
final class AppJwt {

    static final long BACKDATE_SECONDS = 60;
    static final long LIFETIME_SECONDS = 9 * 60;

    private AppJwt() {}

    static String create(String appId, PrivateKey key, Instant now) {
        Base64.Encoder url = Base64.getUrlEncoder().withoutPadding();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "RS256");
        header.put("typ", "JWT");
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iat", now.getEpochSecond() - BACKDATE_SECONDS);
        claims.put("exp", now.getEpochSecond() + LIFETIME_SECONDS);
        claims.put("iss", appId);
        String signingInput = url.encodeToString(Json.write(header).getBytes(StandardCharsets.UTF_8))
                + "."
                + url.encodeToString(Json.write(claims).getBytes(StandardCharsets.UTF_8));
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(key);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + url.encodeToString(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new GithubException(
                    "Cannot sign the GitHub App JWT (" + e.getClass().getSimpleName() + ")", e);
        }
    }
}
