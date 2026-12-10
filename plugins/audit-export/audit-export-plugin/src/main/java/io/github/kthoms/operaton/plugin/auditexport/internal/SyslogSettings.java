/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.internal;

/**
 * The RFC 5424 header values. {@code hostname} and {@code appName} are printable US-ASCII without spaces, as the RFC
 * demands ({@link #validate} checks it).
 */
public record SyslogSettings(int facility, int severity, String appName, String hostname) {

    public SyslogSettings {
        validate(facility, severity, appName, hostname);
    }

    public int priority() {
        return facility * 8 + severity;
    }

    private static void validate(int facility, int severity, String appName, String hostname) {
        if (facility < 0 || facility > 23) {
            throw new IllegalArgumentException("syslogFacility must be 0..23");
        }
        if (severity < 0 || severity > 7) {
            throw new IllegalArgumentException("syslogSeverity must be 0..7");
        }
        requireHeaderField("syslogAppName", appName, 48);
        requireHeaderField("syslogHostname", hostname, 255);
    }

    private static void requireHeaderField(String name, String value, int max) {
        if (value == null || value.isEmpty() || value.length() > max) {
            throw new IllegalArgumentException(name + " must be 1.." + max + " characters");
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 33 || c > 126) {
                throw new IllegalArgumentException(
                        name + " must be printable US-ASCII without spaces (RFC 5424 header field)");
            }
        }
    }
}
