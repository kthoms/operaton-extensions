/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import io.github.kthoms.operaton.connector.ical.internal.LongText;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The validated limits and download settings of one {@link IcalService}. Immutable.
 *
 * @param maxDocumentBytes the largest calendar accepted as input, downloaded or produced, in bytes
 * @param maxEvents the largest number of events (VEVENT components) of a calendar that is read
 * @param maxOccurrences the largest number of occurrences one expansion or free and busy calculation produces
 * @param maxWindowDays the longest window of an expansion or free and busy calculation in days
 * @param connectTimeout the longest wait for a connection to a calendar server
 * @param requestTimeout the longest a download takes, from the request to the last byte of the body
 * @param allowedHosts exact host names or {@code *.suffix} patterns, each with an optional {@code :port}, a download
 *     may call; without a port only the default port of the scheme (443 for https, 80 for http) is allowed; empty
 *     disables downloads
 * @param allowInsecureHttp whether {@code http} URLs are accepted next to {@code https}
 * @param stringVariableLimit the longest text stored as a string variable by the delegate
 * @param prodId the PRODID of calendars the connector creates
 * @param calendarSources the named calendar sources (URL and optional credentials) a process may use by name; every
 *     URL is on {@code allowedHosts}
 */
public record Settings(
        long maxDocumentBytes,
        int maxEvents,
        int maxOccurrences,
        int maxWindowDays,
        Duration connectTimeout,
        Duration requestTimeout,
        List<String> allowedHosts,
        boolean allowInsecureHttp,
        int stringVariableLimit,
        String prodId,
        List<CalendarSource> calendarSources) {

    /** The settings without calendar sources. */
    public Settings(
            long maxDocumentBytes,
            int maxEvents,
            int maxOccurrences,
            int maxWindowDays,
            Duration connectTimeout,
            Duration requestTimeout,
            List<String> allowedHosts,
            boolean allowInsecureHttp,
            int stringVariableLimit,
            String prodId) {
        this(
                maxDocumentBytes,
                maxEvents,
                maxOccurrences,
                maxWindowDays,
                connectTimeout,
                requestTimeout,
                allowedHosts,
                allowInsecureHttp,
                stringVariableLimit,
                prodId,
                List.of());
    }

    public static final long DEFAULT_MAX_DOCUMENT_BYTES = 5L * 1024 * 1024;
    public static final long MAX_DOCUMENT_BYTES = Integer.MAX_VALUE - 8L;
    public static final int DEFAULT_MAX_EVENTS = 5_000;
    public static final int MAX_EVENTS = 1_000_000;
    public static final int DEFAULT_MAX_OCCURRENCES = 5_000;
    public static final int MAX_OCCURRENCES = 1_000_000;
    public static final int DEFAULT_MAX_WINDOW_DAYS = 3_660;
    public static final int MAX_WINDOW_DAYS = 36_600;
    public static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    public static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(30);
    public static final Duration MAX_TIMEOUT = Duration.ofMinutes(10);
    public static final String DEFAULT_PROD_ID = "-//Operaton Extensions//iCalendar connector//EN";

    /** Validates every value.
     *
     * @throws IcalOperationException naming the setting and the allowed range
     */
    public Settings {
        if (maxDocumentBytes < 1 || maxDocumentBytes > MAX_DOCUMENT_BYTES) {
            throw new IcalOperationException("maxDocumentBytes must be between 1 and %d, was %d"
                    .formatted(MAX_DOCUMENT_BYTES, maxDocumentBytes));
        }
        range("maxEvents", maxEvents, 1, MAX_EVENTS);
        range("maxOccurrences", maxOccurrences, 1, MAX_OCCURRENCES);
        range("maxWindowDays", maxWindowDays, 1, MAX_WINDOW_DAYS);
        timeout("connectTimeout", connectTimeout);
        timeout("requestTimeout", requestTimeout);
        if (allowedHosts == null) {
            throw new IcalOperationException("allowedHosts must not be null");
        }
        allowedHosts = List.copyOf(allowedHosts.stream()
                .map(pattern -> pattern == null ? "" : pattern.trim().toLowerCase(Locale.ROOT))
                .toList());
        for (String pattern : allowedHosts) {
            HostPolicy.parsePattern(pattern);
        }
        LongText.checkLimit(stringVariableLimit);
        if (prodId == null || prodId.isBlank() || prodId.chars().anyMatch(Character::isISOControl)) {
            throw new IcalOperationException("prodId must be a non-blank text without control characters");
        }
        if (calendarSources == null) {
            throw new IcalOperationException("calendarSources must not be null");
        }
        calendarSources = List.copyOf(calendarSources);
        HostPolicy policy = new HostPolicy(allowedHosts, allowInsecureHttp);
        Set<String> names = new HashSet<>();
        for (CalendarSource source : calendarSources) {
            if (!names.add(source.name())) {
                throw new IcalOperationException(
                        "The calendar source '%s' is configured twice".formatted(source.name()));
            }
            try {
                java.net.URI uri = policy.require(source.url());
                if (source.auth() != CalendarSource.Auth.NONE
                        && uri.getScheme().equalsIgnoreCase("http")
                        && !HostPolicy.isLoopback(uri.getHost())) {
                    throw new IcalOperationException(
                            "its credentials would be sent unencrypted: a source with basic or bearer auth needs an https URL (allowInsecureHttp does not lift this; only a loopback host such as localhost or 127.0.0.1 may use http)");
                }
            } catch (IcalOperationException e) {
                throw new IcalOperationException(
                        "The calendar source '%s' is not usable: %s".formatted(source.name(), e.getMessage()), e);
            }
        }
    }

    /** The configured source called {@code name}.
     *
     * @throws IcalOperationException when there is none; the message lists the configured names
     */
    public CalendarSource calendarSource(String name) {
        for (CalendarSource source : calendarSources) {
            if (source.name().equals(name)) {
                return source;
            }
        }
        throw new IcalOperationException("Unknown calendar source '%s'; configured: %s"
                .formatted(
                        HostPolicy.clean(String.valueOf(name)),
                        calendarSources.stream().map(CalendarSource::name).toList()));
    }

    /** The default settings: no downloads, the documented limits. */
    public static Settings defaults() {
        return new Settings(
                DEFAULT_MAX_DOCUMENT_BYTES,
                DEFAULT_MAX_EVENTS,
                DEFAULT_MAX_OCCURRENCES,
                DEFAULT_MAX_WINDOW_DAYS,
                DEFAULT_CONNECT_TIMEOUT,
                DEFAULT_REQUEST_TIMEOUT,
                List.of(),
                false,
                LongText.DEFAULT_STRING_VARIABLE_LIMIT,
                DEFAULT_PROD_ID,
                List.of());
    }

    private static void range(String name, long value, long min, long max) {
        if (value < min || value > max) {
            throw new IcalOperationException("%s must be between %d and %d, was %d".formatted(name, min, max, value));
        }
    }

    private static void timeout(String name, Duration value) {
        if (value == null || value.isNegative() || value.isZero() || value.compareTo(MAX_TIMEOUT) > 0) {
            throw new IcalOperationException(
                    "%s must be a duration between 1 millisecond and %s, was %s".formatted(name, MAX_TIMEOUT, value));
        }
    }
}
