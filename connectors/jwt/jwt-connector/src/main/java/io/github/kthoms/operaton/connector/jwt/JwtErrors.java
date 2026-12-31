/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt;

/** The BPMN error code and the reasons of a rejected token, as documented in the README. */
public final class JwtErrors {

    /**
     * The BPMN error code thrown when a token is rejected (bad signature, expired, wrong issuer, ...).
     * The error message starts with one of the reason constants of this class, followed by {@code :}.
     */
    public static final String INVALID_TOKEN = "JWT_INVALID";

    /** The text is not a compact JWS or JWE, or its header or claims are not valid JSON. */
    public static final String MALFORMED = "malformed";
    /** The token is longer than 65536 characters. */
    public static final String TOO_LONG = "too-long";
    /** The token is unsecured ({@code alg} {@code none}). */
    public static final String UNSECURED = "unsecured";
    /** A signed token was expected and an encrypted one was given, or the other way round. */
    public static final String WRONG_FORM = "wrong-form";
    /** The header names an algorithm or encryption method the key does not allow. */
    public static final String ALGORITHM_NOT_ALLOWED = "algorithm-not-allowed";
    /** The header names a {@code typ} the key does not allow. */
    public static final String TYPE_NOT_ALLOWED = "type-not-allowed";
    /** The header carries {@code crit} parameters or a {@code zip} compression. */
    public static final String UNSUPPORTED_HEADER = "unsupported-header";
    /** No key matches the header's {@code kid} and algorithm (after a JWKS refresh). */
    public static final String UNKNOWN_KEY = "unknown-key";
    /** The signature does not verify with any matching key. */
    public static final String BAD_SIGNATURE = "bad-signature";
    /** The token cannot be decrypted with the key. */
    public static final String DECRYPTION_FAILED = "decryption-failed";
    /** {@code exp} is in the past, beyond the clock skew. */
    public static final String EXPIRED = "expired";
    /** {@code nbf} or {@code iat} is in the future, beyond the clock skew. */
    public static final String NOT_YET_VALID = "not-yet-valid";
    /** {@code iss} is not the expected issuer. */
    public static final String ISSUER_MISMATCH = "issuer-mismatch";
    /** {@code aud} does not contain an accepted audience. */
    public static final String AUDIENCE_MISMATCH = "audience-mismatch";
    /** A required claim is absent. */
    public static final String MISSING_CLAIM = "missing-claim";

    private JwtErrors() {}
}
