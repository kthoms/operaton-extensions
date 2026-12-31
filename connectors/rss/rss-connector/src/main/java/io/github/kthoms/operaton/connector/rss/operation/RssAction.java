/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.operation;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import io.github.kthoms.operaton.connector.rss.feed.FeedEntry;
import io.github.kthoms.operaton.connector.rss.feed.FeedService;
import io.github.kthoms.operaton.connector.rss.feed.FetchRequest;
import io.github.kthoms.operaton.connector.rss.feed.FetchResult;
import io.github.kthoms.operaton.connector.rss.internal.Values;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * Executes the fetch operation from its parameters; shared by the {@code rss-fetch} connector and the {@code rss}
 * delegate. Stateless apart from the thread-safe service.
 *
 * <p>Parameters (strings may come from literal BPMN input parameters; a parameter whose value is {@code null} counts
 * as absent): {@value #URL} (required); {@value #SINCE_ID} or {@value #SINCE_DATE} (at most one; a date is an ISO-8601
 * instant or date-time with offset, or a {@code java.util.Date}, {@code Instant}, {@code OffsetDateTime} or
 * {@code ZonedDateTime}); {@value #ETAG} and {@value #LAST_MODIFIED} (the validators of the previous answer, for a
 * conditional GET); {@value #MAX_RESULTS} (an integer from 1 to {@code maxEntries}). Any other parameter name fails
 * the call.
 *
 * <p>Outputs, all always present (a value can be {@code null} where stated): {@code entries} (a list of maps, the
 * oldest new entry first, see {@link FeedEntry#toMap()}), {@code entryCount}, {@code notModified}, {@code hasMore},
 * {@code markerFound} ({@code null} without {@code sinceId}), {@code nextSinceId}, {@code nextSinceDate} (ISO-8601
 * instant), {@code etag}, {@code lastModified}, {@code feedTitle}, {@code feedLink} and {@code feedType} (each
 * {@code null} when unknown). See {@link FetchResult}.
 */
public final class RssAction {

    public static final String URL = "url";
    public static final String SINCE_ID = "sinceId";
    public static final String SINCE_DATE = "sinceDate";
    public static final String ETAG = "etag";
    public static final String LAST_MODIFIED = "lastModified";
    public static final String MAX_RESULTS = "maxResults";

    /** Every parameter name the operation reads. */
    public static final Set<String> PARAMETERS = Set.of(URL, SINCE_ID, SINCE_DATE, ETAG, LAST_MODIFIED, MAX_RESULTS);

    /** Every output name, in the order of the outputs map. */
    public static final List<String> OUTPUTS = List.of(
            "entries",
            "entryCount",
            "notModified",
            "hasMore",
            "markerFound",
            "nextSinceId",
            "nextSinceDate",
            "etag",
            "lastModified",
            "feedTitle",
            "feedLink",
            "feedType");

    private RssAction() {}

    /**
     * Runs the operation.
     *
     * @param service the configured service
     * @param parameters the parameters by name
     * @return the outputs by name, in the order of {@link #OUTPUTS}
     * @throws RssConnectorException for an unknown or invalid parameter, or as {@link FeedService#fetch}
     */
    public static Map<String, Object> execute(FeedService service, Map<String, Object> parameters) {
        return guarded(() -> run(service, parameters));
    }

    /**
     * Runs {@code call} and turns an {@link IllegalArgumentException} (a library refusing a value; its message can
     * quote the value) into an {@link RssConnectorException} with the class name only, so none reaches the engine
     * unwrapped.
     */
    static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (IllegalArgumentException e) {
            throw RssConnectorException.libraryFailure("The call failed on an invalid value", e);
        }
    }

    private static Map<String, Object> run(FeedService service, Map<String, Object> parameters) {
        Set<String> unknown = new TreeSet<>(parameters.keySet());
        unknown.removeAll(PARAMETERS);
        if (!unknown.isEmpty()) {
            throw new RssConnectorException("Unknown parameter(s) %s; allowed: %s"
                    .formatted(unknown.stream().map(Values::printable).toList(), new TreeSet<>(PARAMETERS)));
        }
        FetchRequest request = new FetchRequest(
                Values.requireString(parameters, URL),
                Values.string(parameters, SINCE_ID),
                instant(parameters.get(SINCE_DATE)),
                Values.string(parameters, ETAG),
                Values.string(parameters, LAST_MODIFIED),
                Values.integer(parameters, MAX_RESULTS));
        return outputs(service.fetch(request));
    }

    /**
     * The outputs of a result.
     *
     * @param result the result
     * @return the outputs by name, in the order of {@link #OUTPUTS}
     */
    public static Map<String, Object> outputs(FetchResult result) {
        List<Map<String, Object>> entries = new ArrayList<>();
        for (FeedEntry entry : result.entries()) {
            entries.add(entry.toMap());
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        for (String output : OUTPUTS) {
            outputs.put(output, value(output, result, entries));
        }
        return outputs;
    }

    private static Object value(String output, FetchResult result, List<Map<String, Object>> entries) {
        return switch (output) {
            case "entries" -> entries;
            case "entryCount" -> entries.size();
            case "notModified" -> result.notModified();
            case "hasMore" -> result.hasMore();
            case "markerFound" -> result.markerFound();
            case "nextSinceId" -> result.nextSinceId();
            case "nextSinceDate" ->
                result.nextSinceDate() == null ? null : result.nextSinceDate().toString();
            case "etag" -> result.etag();
            case "lastModified" -> result.lastModified();
            case "feedTitle" -> result.feedTitle();
            case "feedLink" -> result.feedLink();
            case "feedType" -> result.feedType();
            default -> throw new IllegalStateException("not implemented: the output '" + output + "'");
        };
    }

    private static Instant instant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Instant instant) {
            return instant;
        }
        if (value instanceof Date date) {
            return date.toInstant();
        }
        if (value instanceof OffsetDateTime time) {
            return time.toInstant();
        }
        if (value instanceof ZonedDateTime time) {
            return time.toInstant();
        }
        if (value instanceof CharSequence text) {
            String trimmed = text.toString().trim();
            if (trimmed.isEmpty()) {
                throw new RssConnectorException("Parameter '%s' must not be blank".formatted(SINCE_DATE));
            }
            try {
                return OffsetDateTime.parse(trimmed).toInstant();
            } catch (DateTimeParseException e) {
                throw new RssConnectorException(
                        "Parameter '%s' must be an ISO-8601 date-time with an offset or Z, such as 2026-03-02T09:00:00Z, was '%s'"
                                .formatted(SINCE_DATE, Values.printable(trimmed)),
                        new RssConnectorException.LibraryFailure(e));
            }
        }
        throw new RssConnectorException("Parameter '%s' must be a date-time, got %s"
                .formatted(SINCE_DATE, value.getClass().getName()));
    }
}
