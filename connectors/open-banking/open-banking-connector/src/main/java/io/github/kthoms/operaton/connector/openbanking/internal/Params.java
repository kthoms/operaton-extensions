/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking.internal;

import io.github.kthoms.operaton.connector.openbanking.OpenBankingException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Typed, fail-loud access to the parameters of one call (modelled on connectors/stripe). Not API. */
public final class Params {

    private static final int MAX_TEXT = 2048;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.\\-]{1,128}");

    private final String operation;
    private final Map<String, Object> values;

    public Params(String operation, Map<String, Object> values) {
        this.operation = operation;
        this.values = values;
    }

    /** Fails for every parameter that is not in {@code allowed}: a misspelling is never ignored. */
    public void rejectUnknown(Set<String> allowed) {
        Set<String> unknown = new TreeSet<>(values.keySet());
        unknown.removeAll(allowed);
        if (!unknown.isEmpty()) {
            throw new OpenBankingException(
                    operation + ": unknown parameter(s) " + unknown + "; allowed: " + new TreeSet<>(allowed));
        }
    }

    /** Fails when one of {@code names} is set: it belongs to the other provider. */
    public void rejectForProvider(String provider, String... names) {
        for (String name : names) {
            if (has(name)) {
                throw new OpenBankingException(operation + ": parameter '" + name + "' is not supported for provider "
                        + provider + " (check the connection of the call)");
            }
        }
    }

    public boolean has(String name) {
        Object value = values.get(name);
        return value != null && !value.toString().isBlank();
    }

    /** A string parameter; blank counts as absent. */
    public String string(String name) {
        Object value = values.get(name);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        if (text.length() > MAX_TEXT) {
            throw new OpenBankingException(
                    operation + ": parameter '" + name + "' is longer than the allowed " + MAX_TEXT + " characters");
        }
        return text.isBlank() ? null : text.strip();
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new OpenBankingException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /**
     * An identifier that goes into a URL path or query: letters, digits, {@code _ . -}, 1 to 128 characters, not only
     * dots (no {@code .} or {@code ..} path segment).
     */
    public String id(String name) {
        String value = requiredString(name);
        return checkId(name, value);
    }

    /** As {@link #id}, {@code null} when absent. */
    public String optionalId(String name) {
        String value = string(name);
        return value == null ? null : checkId(name, value);
    }

    private String checkId(String name, String value) {
        if (!ID.matcher(value).matches()) {
            throw new OpenBankingException(
                    operation + ": parameter '" + name + "' must be 1 to 128 letters, digits, '_', '.' or '-'");
        }
        if (value.chars().allMatch(c -> c == '.')) {
            // '.' and '..' are path segments: URL encoding keeps dots, so they would change the path of the request
            throw new OpenBankingException(operation + ": parameter '" + name + "' must not consist of dots only");
        }
        return value;
    }

    /** A boolean parameter; {@code fallback} when absent. */
    public boolean bool(String name, boolean fallback) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true")) {
            return true;
        }
        if (text.equalsIgnoreCase("false")) {
            return false;
        }
        throw new OpenBankingException(operation + ": parameter '" + name + "' must be true or false");
    }

    /** A whole number between {@code min} and {@code max}; {@code fallback} when absent. A fraction is refused. */
    public int integer(String name, int min, int max, int fallback) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        long number;
        try {
            number = new BigDecimal(value.toString().trim()).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new OpenBankingException(operation + ": parameter '" + name + "' must be a whole number");
        }
        if (number < min || number > max) {
            throw new OpenBankingException(operation + ": parameter '" + name + "' must be between " + min + " and "
                    + max + ", was " + number);
        }
        return (int) number;
    }

    /** An ISO 8601 date ({@code 2026-01-31}), {@code null} when absent. */
    public LocalDate date(String name) {
        Object value = values.get(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        try {
            return LocalDate.parse(value.toString().trim());
        } catch (DateTimeParseException e) {
            throw new OpenBankingException(operation + ": parameter '" + name + "' must be a date such as 2026-01-31");
        }
    }

    /**
     * An absolute {@code http} or {@code https} URL without credentials or fragment, at most 1024 characters: the
     * address the end user returns to. It is only passed to the provider, never called from here.
     */
    public String redirect(String name) {
        String value = requiredString(name);
        return checkRedirect(name, value);
    }

    /** As {@link #redirect}, {@code null} when absent. */
    public String optionalRedirect(String name) {
        String value = string(name);
        return value == null ? null : checkRedirect(name, value);
    }

    private String checkRedirect(String name, String value) {
        String problem = null;
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (value.length() > 1024) {
                problem = "is longer than 1024 characters";
            } else if (uri.getHost() == null || scheme == null) {
                problem = "must be an absolute http(s) URL with a host";
            } else if (!scheme.equalsIgnoreCase("https") && !scheme.equalsIgnoreCase("http")) {
                problem = "must use https or http";
            } else if (uri.getUserInfo() != null || uri.getFragment() != null) {
                problem = "must not contain credentials or a fragment";
            }
        } catch (URISyntaxException e) {
            problem = "is not a valid URL";
        }
        if (problem != null) {
            // the value is not quoted: an unparsable authority can hold a credential
            throw new OpenBankingException(operation + ": parameter '" + name + "' " + problem);
        }
        return value;
    }
}
