/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

/**
 * A source of secrets. A lookup either finds the value, reports that this source does not hold the name (the
 * resolver then asks the next provider), or throws a
 * {@link io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException} when the source cannot answer
 * (unreachable, permission denied, unreadable): a failure never falls through to the next provider, so a broken
 * source is never hidden by another one.
 *
 * <p>Implementations are thread-safe.
 */
public interface SecretProvider {

    /**
     * The provider's id in the {@code providers} setting.
     *
     * @return {@code environment}, {@code directory} or {@code vault}
     */
    String id();

    /**
     * Looks a name up.
     *
     * @param name the validated name
     * @return the value, or where it was looked for
     */
    Lookup lookup(SecretName name);

    /**
     * The outcome of a lookup. {@link #toString()} never shows the value.
     *
     * @param value the secret value, or {@code null} when not found
     * @param missingReason where the name was looked for, when not found
     */
    record Lookup(String value, String missingReason) {

        /**
         * A found value.
         *
         * @param value the non-empty secret value
         * @return the lookup
         */
        public static Lookup found(String value) {
            return new Lookup(value, null);
        }

        /**
         * A name this provider does not hold.
         *
         * @param reason where it was looked for, for the not-found message
         * @return the lookup
         */
        public static Lookup missing(String reason) {
            return new Lookup(null, reason);
        }

        /**
         * Whether the value was found.
         *
         * @return {@code true} when found
         */
        public boolean isFound() {
            return value != null;
        }

        @Override
        public String toString() {
            return isFound() ? "Lookup[found]" : "Lookup[missing: " + missingReason + "]";
        }
    }
}
