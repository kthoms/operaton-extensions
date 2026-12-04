/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.auth;

import io.github.kthoms.operaton.connector.webhook.RequestRejectedException;
import io.github.kthoms.operaton.connector.webhook.WebhookPreset;
import io.github.kthoms.operaton.connector.webhook.WebhookRequest;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Verifies an HMAC signature of the raw request body, with optional replay protection.
 *
 * <p>Layouts ({@link SignatureScheme}): {@code SIMPLE} reads one signature from a header, strips a configurable prefix
 * ({@code sha256=}), decodes it as hex or Base64 and compares it with the HMAC of the body, or of a template such as
 * {@code {timestamp}.{body}} when the sender signs a timestamp header as well. {@code STRIPE} reads
 * {@code t=<seconds>,v1=<hex>} and signs {@code <t>.<body>}. With a tolerance, deliveries whose timestamp is further
 * from the clock than the tolerance are refused, which stops replays of captured requests.
 *
 * <p>A missing signature header is a 401; a malformed or wrong signature and a timestamp outside the tolerance are 403.
 * The comparison is constant-time ({@link MessageDigest#isEqual}); several secrets are accepted so that a secret can
 * be rotated. Secrets never appear in messages or {@link #toString()}. Immutable and thread-safe.
 */
public final class HmacVerifier implements RequestVerifier {

    private static final String BODY = "{body}";
    private static final String TIMESTAMP = "{timestamp}";

    private final List<byte[]> secrets;
    private final String header;
    private final HmacAlgorithm algorithm;
    private final String prefix;
    private final SignatureEncoding encoding;
    private final SignatureScheme scheme;
    private final String timestampHeader;
    private final String signedPayload;
    private final Duration tolerance;

    private HmacVerifier(Builder b) {
        if (b.secrets.isEmpty()) {
            throw new IllegalArgumentException("HMAC verification needs at least one secret");
        }
        List<byte[]> keys = new ArrayList<>();
        for (String secret : b.secrets) {
            if (secret == null || secret.isEmpty()) {
                throw new IllegalArgumentException("HMAC secret must not be empty");
            }
            keys.add(secret.getBytes(StandardCharsets.UTF_8));
        }
        this.secrets = List.copyOf(keys);
        this.scheme = b.scheme;
        this.algorithm = b.algorithm;
        this.encoding = b.encoding;
        this.prefix = b.prefix;
        this.header = b.header;
        if (header == null || header.isBlank()) {
            throw new IllegalArgumentException("HMAC verification needs the name of the signature header");
        }
        this.timestampHeader = b.timestampHeader;
        this.tolerance = b.tolerance;
        if (tolerance != null && (tolerance.isZero() || tolerance.isNegative())) {
            throw new IllegalArgumentException("HMAC timestamp tolerance must be positive");
        }
        if (scheme == SignatureScheme.SIMPLE) {
            if (tolerance != null && timestampHeader == null) {
                throw new IllegalArgumentException("a timestamp tolerance needs a timestamp header");
            }
            String template =
                    b.signedPayload != null ? b.signedPayload : timestampHeader != null ? "{timestamp}.{body}" : BODY;
            if (!template.contains(BODY)) {
                throw new IllegalArgumentException("signed payload template '" + template + "' must contain {body}");
            }
            if (template.contains(TIMESTAMP) && timestampHeader == null) {
                throw new IllegalArgumentException(
                        "signed payload template uses {timestamp} but no timestamp header is set");
            }
            this.signedPayload = template;
        } else {
            this.signedPayload = null;
        }
    }

    /** Starts a verifier (scheme {@code SIMPLE}, HmacSHA256, hex, no prefix, no replay protection). */
    public static Builder builder() {
        return new Builder();
    }

    @Override
    public void verify(WebhookRequest request, Instant now) {
        String headerValue = request.header(header);
        if (headerValue == null || headerValue.isBlank()) {
            throw RequestRejectedException.unauthorized(
                    "missing_signature", "header '%s' with the signature is required".formatted(header));
        }
        if (scheme == SignatureScheme.STRIPE) {
            verifyStripe(request, headerValue, now);
        } else {
            verifySimple(request, headerValue, now);
        }
    }

    private void verifySimple(WebhookRequest request, String headerValue, Instant now) {
        String timestamp = null;
        if (timestampHeader != null) {
            timestamp = request.header(timestampHeader);
            if (timestamp == null || timestamp.isBlank()) {
                throw RequestRejectedException.unauthorized(
                        "missing_timestamp", "header '%s' with the timestamp is required".formatted(timestampHeader));
            }
            timestamp = timestamp.trim();
            checkTolerance(timestamp, now);
        }
        String value = headerValue.trim();
        if (!prefix.isEmpty()) {
            if (!value.startsWith(prefix)) {
                throw invalidSignature("header '%s' must start with '%s'".formatted(header, prefix));
            }
            value = value.substring(prefix.length());
        }
        byte[] given = decode(value);
        byte[] signed = expand(signedPayload, timestamp, request.body());
        if (!matchesAny(signed, List.of(given))) {
            throw invalidSignature("the signature does not match the body");
        }
    }

    private void verifyStripe(WebhookRequest request, String headerValue, Instant now) {
        String timestamp = null;
        List<byte[]> candidates = new ArrayList<>();
        for (String part : headerValue.split(",")) {
            int eq = part.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String name = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (name.equals("t")) {
                timestamp = value;
            } else if (name.equals("v1")) {
                try {
                    candidates.add(SignatureEncoding.HEX.decode(value));
                } catch (IllegalArgumentException e) {
                    // an undecodable candidate can never match; the others (or the lack of any) decide
                    continue;
                }
            }
        }
        if (timestamp == null || candidates.isEmpty()) {
            throw invalidSignature("header '%s' must contain t=<seconds> and v1=<signature>".formatted(header));
        }
        checkTolerance(timestamp, now);
        byte[] signed = expand("{timestamp}.{body}", timestamp, request.body());
        if (!matchesAny(signed, candidates)) {
            throw invalidSignature("the signature does not match the body");
        }
    }

    private void checkTolerance(String timestamp, Instant now) {
        long seconds;
        try {
            seconds = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            throw RequestRejectedException.forbidden("invalid_timestamp", "the timestamp is not a number of seconds");
        }
        if (tolerance != null) {
            long skew = Math.abs(now.getEpochSecond() - seconds);
            if (skew > tolerance.getSeconds()) {
                throw RequestRejectedException.forbidden(
                        "timestamp_out_of_tolerance",
                        "the timestamp is %d seconds off, more than the tolerance of %d seconds"
                                .formatted(skew, tolerance.getSeconds()));
            }
        }
    }

    private byte[] decode(String value) {
        try {
            return encoding.decode(value);
        } catch (IllegalArgumentException e) {
            throw invalidSignature("the signature in header '%s' is not valid %s".formatted(header, encoding));
        }
    }

    private static RequestRejectedException invalidSignature(String message) {
        return RequestRejectedException.forbidden("invalid_signature", message);
    }

    private static byte[] expand(String template, String timestamp, byte[] body) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 32);
        int i = 0;
        while (i < template.length()) {
            if (template.startsWith(BODY, i)) {
                out.writeBytes(body);
                i += BODY.length();
            } else if (template.startsWith(TIMESTAMP, i)) {
                out.writeBytes(timestamp.getBytes(StandardCharsets.UTF_8));
                i += TIMESTAMP.length();
            } else {
                int next = nextPlaceholder(template, i + 1);
                out.writeBytes(template.substring(i, next).getBytes(StandardCharsets.UTF_8));
                i = next;
            }
        }
        return out.toByteArray();
    }

    private static int nextPlaceholder(String template, int from) {
        int body = template.indexOf(BODY, from);
        int timestamp = template.indexOf(TIMESTAMP, from);
        int next = template.length();
        if (body >= 0) {
            next = Math.min(next, body);
        }
        if (timestamp >= 0) {
            next = Math.min(next, timestamp);
        }
        return next;
    }

    /** Whether any secret produces any of the given signatures; every combination is compared, none short-circuits. */
    private boolean matchesAny(byte[] signed, List<byte[]> givenSignatures) {
        boolean match = false;
        for (byte[] secret : secrets) {
            byte[] expected = hmac(secret, signed);
            for (byte[] given : givenSignatures) {
                match |= MessageDigest.isEqual(expected, given);
            }
        }
        return match;
    }

    private byte[] hmac(byte[] secret, byte[] data) {
        try {
            Mac mac = Mac.getInstance(algorithm.jcaName());
            mac.init(new SecretKeySpec(secret, algorithm.jcaName()));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot compute " + algorithm.jcaName(), e);
        }
    }

    @Override
    public String toString() {
        return "HmacVerifier[header=%s, scheme=%s, algorithm=%s, secrets=%d]"
                .formatted(header, scheme, algorithm, secrets.size());
    }

    /** Builder; not thread-safe. */
    public static final class Builder {
        private final List<String> secrets = new ArrayList<>();
        private String header;
        private HmacAlgorithm algorithm = HmacAlgorithm.SHA256;
        private String prefix = "";
        private SignatureEncoding encoding = SignatureEncoding.HEX;
        private SignatureScheme scheme = SignatureScheme.SIMPLE;
        private String timestampHeader;
        private String signedPayload;
        private Duration tolerance;

        private Builder() {}

        /** Applies the signature settings of a well-known sender; later calls may still override them. */
        public Builder preset(WebhookPreset preset) {
            preset.configure(this);
            return this;
        }

        /** Accepts signatures made with this secret; call again to accept several (rotation). */
        public Builder secret(String secret) {
            this.secrets.add(secret);
            return this;
        }

        /** The header that carries the signature. */
        public Builder header(String header) {
            this.header = header;
            return this;
        }

        /** The HMAC algorithm. */
        public Builder algorithm(HmacAlgorithm algorithm) {
            this.algorithm = Objects.requireNonNull(algorithm, "algorithm");
            return this;
        }

        /** What precedes the signature in the header, for example {@code sha256=}; case-sensitive. */
        public Builder prefix(String prefix) {
            this.prefix = Objects.requireNonNull(prefix, "prefix");
            return this;
        }

        /** How the signature is encoded. */
        public Builder encoding(SignatureEncoding encoding) {
            this.encoding = Objects.requireNonNull(encoding, "encoding");
            return this;
        }

        /** The layout of the signature header. */
        public Builder scheme(SignatureScheme scheme) {
            this.scheme = Objects.requireNonNull(scheme, "scheme");
            return this;
        }

        /** For scheme {@code SIMPLE}: the header with the timestamp (unix seconds) the sender signs. */
        public Builder timestampHeader(String timestampHeader) {
            this.timestampHeader = timestampHeader;
            return this;
        }

        /**
         * For scheme {@code SIMPLE}: what is signed, with the placeholders {@code {body}} and {@code {timestamp}};
         * default {@code {body}}, or {@code {timestamp}.{body}} when a timestamp header is set.
         */
        public Builder signedPayload(String signedPayload) {
            this.signedPayload = signedPayload;
            return this;
        }

        /** Refuses deliveries whose timestamp is further from the clock than this; {@code null} disables the check. */
        public Builder tolerance(Duration tolerance) {
            this.tolerance = tolerance;
            return this;
        }

        /** Builds the verifier. */
        public HmacVerifier build() {
            return new HmacVerifier(this);
        }
    }
}
