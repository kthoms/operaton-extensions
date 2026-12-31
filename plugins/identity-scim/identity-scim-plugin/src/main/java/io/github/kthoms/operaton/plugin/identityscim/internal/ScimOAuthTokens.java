/*
 * Copyright CIB software GmbH and/or licensed to CIB software GmbH
 * under one or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information regarding copyright
 * ownership. CIB software licenses this file to you under the Apache License,
 * Version 2.0; you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/cibseven/cibseven/blob/main/engine-plugins/identity-scim/src/main/java/org/cibseven/bpm/identity/impl/scim/ScimClient.java (Apache-2.0)
 * Ported: the OAuth 2.0 client credentials request (refreshOAuth2Token) and the early renewal of the token.
 * Changes: JDK HttpClient, one shared token (token requests serialized with a bounded wait, the request made
 * outside the monitor) instead of a mutable store object, the token
 * is renewed 30 seconds (at most half its lifetime) before it expires, errors name the OAuth error code.
 */
package io.github.kthoms.operaton.plugin.identityscim.internal;

import io.github.kthoms.operaton.plugin.identityscim.ScimSettings;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import org.operaton.bpm.engine.impl.identity.IdentityProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fetches and caches an OAuth 2.0 access token (client credentials grant) for the SCIM requests.
 *
 * <p>Thread-safe: token requests are serialized so that concurrent identity queries share one; a thread that waits
 * for the token request of another thread waits at most the request timeout and then fails. The token request is made outside the monitor, so {@link #invalidate(String)} never waits
 * for the network.
 */
final class ScimOAuthTokens implements ScimAuthenticator {

    private static final Logger LOG = LoggerFactory.getLogger(ScimOAuthTokens.class);
    private static final long DEFAULT_LIFETIME_SECONDS = 300;
    private static final long MAX_SKEW_SECONDS = 30;

    private final ScimSettings.Credentials credentials;
    private final HttpClient http;
    private final Duration requestTimeout;
    private final LongSupplier nanoClock;
    private final Duration fetchWait;
    /** Serializes the token requests; taken with a wait bounded by {@link #fetchWait}. */
    private final ReentrantLock fetchLock = new ReentrantLock();

    // guarded by this (short sections only; the token request is made outside the monitor)
    private String token;
    private long expiresAtNanos;

    ScimOAuthTokens(
            ScimSettings.Credentials credentials, HttpClient http, Duration requestTimeout, LongSupplier nanoClock) {
        this(credentials, http, requestTimeout, nanoClock, requestTimeout);
    }

    /**
     * @param fetchWait how long a thread waits for the token request of another thread; the request timeout in
     *     production, shorter in tests
     */
    ScimOAuthTokens(
            ScimSettings.Credentials credentials,
            HttpClient http,
            Duration requestTimeout,
            LongSupplier nanoClock,
            Duration fetchWait) {
        this.credentials = credentials;
        this.http = http;
        this.requestTimeout = requestTimeout;
        this.nanoClock = nanoClock;
        this.fetchWait = fetchWait;
    }

    @Override
    public String authorizationHeader() {
        String valid = valid();
        if (valid != null) {
            return "Bearer " + valid;
        }
        acquire();
        try {
            valid = valid(); // another thread may have fetched it while this one waited
            return "Bearer " + (valid != null ? valid : fetch());
        } finally {
            fetchLock.unlock();
        }
    }

    /** The cached token while it has not expired; else null. */
    private synchronized String valid() {
        return token != null && nanoClock.getAsLong() - expiresAtNanos < 0 ? token : null;
    }

    private void acquire() {
        try {
            if (!fetchLock.tryLock(fetchWait.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new IdentityProviderException("Waiting for the OAuth2 token request of another thread to "
                        + credentials.tokenUrl() + " took longer than " + fetchWait + " (the request timeout)");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IdentityProviderException(
                    "Interrupted while waiting for the OAuth2 token request to " + credentials.tokenUrl(), e);
        }
    }

    @Override
    public boolean refreshable() {
        return true;
    }

    @Override
    public synchronized void invalidate(String rejected) {
        if (token != null && ("Bearer " + token).equals(rejected)) {
            token = null;
        }
    }

    @Override
    public synchronized void clear() {
        token = null;
    }

    /** Requests a token over the network; called with {@link #fetchLock} held and never under the monitor. */
    private String fetch() {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("grant_type", "client_credentials");
        form.put("client_id", credentials.clientId());
        form.put("client_secret", credentials.clientSecret());
        form.put("scope", credentials.scope());
        TokenEndpoint.Response response = TokenEndpoint.post(http, credentials.tokenUrl(), form, requestTimeout);
        if (response.status() != 200) {
            throw new IdentityProviderException("The OAuth2 token request to " + credentials.tokenUrl()
                    + " failed with status " + response.status() + describe(response));
        }
        String accessToken = response.text("access_token");
        if (accessToken == null || accessToken.isBlank()) {
            throw new IdentityProviderException(
                    "The OAuth2 token endpoint " + credentials.tokenUrl() + " answered 200 without an access_token");
        }
        long lifetime = DEFAULT_LIFETIME_SECONDS;
        if (response.body().hasNonNull("expires_in")
                && response.body().get("expires_in").canConvertToLong()) {
            lifetime = Math.max(1, response.body().get("expires_in").asLong());
        }
        long skew = Math.min(MAX_SKEW_SECONDS, lifetime / 2);
        long expiresAt =
                nanoClock.getAsLong() + Duration.ofSeconds(lifetime - skew).toNanos();
        synchronized (this) {
            this.token = accessToken;
            this.expiresAtNanos = expiresAt;
        }
        LOG.debug("Fetched an OAuth2 access token for the SCIM client, valid for {} seconds", lifetime);
        return accessToken;
    }

    static String describe(TokenEndpoint.Response response) {
        if (response.oversized()) {
            return " (the answer exceeded the " + TokenEndpoint.MAX_BODY_BYTES + " byte cap and was not read)";
        }
        String error = response.text("error");
        String description = response.text("error_description");
        if (error == null && description == null) {
            return "";
        }
        return " (" + (error == null ? "" : error) + (description == null ? "" : ": " + abbreviate(description)) + ")";
    }

    private static String abbreviate(String text) {
        return text.length() <= 200 ? text : text.substring(0, 200) + "...";
    }
}
