/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.internal;

import io.github.kthoms.operaton.connector.payments.PaymentsException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/** Typed, fail-loud access to the parameters of one call (modelled on the parameter handling of connectors/open-banking). Not API. */
public final class Params {

    /**
     * Names that are configuration, never call input, compared case-insensitively: a local variable with one of these
     * names is refused by a delegate even when the modeller set it for another purpose (CFG-12).
     */
    private static final Set<String> FORBIDDEN = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "apikey",
            "hmackey",
            "clientid",
            "clientsecret",
            "webhookid",
            "merchantaccount",
            "adyenurlprefix",
            "baseurl",
            "testbaseurl",
            "notificationurl",
            "authorization");

    private static String normal(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[-_. ]", "");
    }

    /**
     * The names a delegate refuses as local variables, in their normal form: lower case without separators. A name is
     * compared in that form, so {@code api-key}, {@code api_key}, {@code API.KEY} and {@code apiKey} are one name.
     */
    public static Set<String> forbiddenNames() {
        return FORBIDDEN;
    }

    private static final int MAX_TEXT = 2048;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.\\-]{1,128}");
    private static final Pattern REFERENCE = Pattern.compile("[\\x20-\\x7E]{1,80}");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_.\\-]{1,64}");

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
            throw new PaymentsException(
                    operation + ": unknown parameter(s) " + unknown + "; allowed: " + new TreeSet<>(allowed));
        }
    }

    /**
     * Fails when one of {@code names} is a credential or endpoint name (see the class comment): those are
     * configuration. The message names the variable, never its value.
     */
    public static void rejectForbidden(Set<String> names, String operation) {
        for (String name : new TreeSet<>(names)) {
            if (FORBIDDEN.contains(normal(name))) {
                throw new PaymentsException(operation + ": the variable '" + name
                        + "' is named like a credential or an endpoint, which is configuration of the connection and"
                        + " never call input");
            }
        }
    }

    /** Fails when one of {@code names} is set: it does not belong to the provider of the connection. */
    public void rejectForProvider(String provider, String... names) {
        for (String name : names) {
            if (has(name)) {
                throw new PaymentsException(operation + ": parameter '" + name + "' is not supported for provider "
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
            throw new PaymentsException(
                    operation + ": parameter '" + name + "' is longer than the allowed " + MAX_TEXT + " characters");
        }
        return text.isBlank() ? null : text.strip();
    }

    public String requiredString(String name) {
        String value = string(name);
        if (value == null) {
            throw new PaymentsException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /**
     * An identifier that goes into a URL path: letters, digits, {@code _ . -}, 1 to 128 characters, not only dots (no
     * {@code .} or {@code ..} path segment).
     */
    public String id(String name) {
        String value = requiredString(name);
        if (!ID.matcher(value).matches()) {
            throw new PaymentsException(
                    operation + ": parameter '" + name + "' must be 1 to 128 letters, digits, '_', '.' or '-'");
        }
        if (value.chars().allMatch(c -> c == '.')) {
            // '.' and '..' are path segments: URL encoding keeps dots, so they would change the path of the request
            throw new PaymentsException(operation + ": parameter '" + name + "' must not consist of dots only");
        }
        return value;
    }

    /** The merchant reference: 1 to 80 printable ASCII characters (Adyen allows 80). {@code null} when absent. */
    public String reference(String name) {
        String value = string(name);
        if (value != null && !REFERENCE.matcher(value).matches()) {
            throw new PaymentsException(
                    operation + ": parameter '" + name + "' must be 1 to 80 printable ASCII characters");
        }
        return value;
    }

    /** As {@link #reference}; fails when absent. */
    public String requiredReference(String name) {
        String value = reference(name);
        if (value == null) {
            throw new PaymentsException(operation + ": parameter '" + name + "' is required");
        }
        return value;
    }

    /** The description shown to the customer: at most 127 characters (PayPal's limit), no control characters. */
    public String description(String name) {
        String value = string(name);
        if (value == null) {
            return null;
        }
        if (value.length() > 127 || value.chars().anyMatch(Character::isISOControl)) {
            throw new PaymentsException(
                    operation + ": parameter '" + name + "' must be at most 127 characters without control characters");
        }
        return value;
    }

    /** An explicit idempotency key: 1 to 64 letters, digits, {@code _ . -}. {@code null} when absent. */
    public String idempotencyKey(String name) {
        String value = string(name);
        if (value != null && !KEY.matcher(value).matches()) {
            throw new PaymentsException(
                    operation + ": parameter '" + name + "' must be 1 to 64 letters, digits, '_', '.' or '-'");
        }
        return value;
    }

    /**
     * The amount of the call: {@code amount} (a decimal) with {@code currency}.
     *
     * @param required whether the pair must be present; when optional, giving only one of the two fails
     * @return the amount, or {@code null} when optional and absent
     */
    public Money.Amount amount(boolean required) {
        return amount(required, Money::fractionDigits);
    }

    /** As {@link #amount(boolean)} with the provider's own number of decimals for the currency. */
    public Money.Amount amount(boolean required, BiFunction<String, String, Integer> decimals) {
        Object amount = values.get("amount");
        String currency = string("currency");
        boolean hasAmount = amount != null && !amount.toString().isBlank();
        if (!hasAmount && currency == null && !required) {
            return null;
        }
        return Money.parse(operation, hasAmount ? amount.toString() : null, currency, decimals);
    }

    /**
     * The address the customer returns to: an absolute {@code https} URL ({@code http} only for a loopback host)
     * without credentials, fragment or dot segments, at most 1024 characters, that matches an entry of the connection's
     * {@code allowed-return-urls}. It is only passed to the provider, never called from here.
     *
     * @param allowed the connection's allowed return URLs; empty refuses every return URL
     */
    public String returnUrl(String name, List<String> allowed) {
        return checkUrl(name, requiredString(name), allowed);
    }

    /** As {@link #returnUrl}, {@code null} when absent (the allow-list is required either way). */
    public String optionalReturnUrl(String name, List<String> allowed) {
        requireAllowList(allowed);
        String value = string(name);
        return value == null ? null : checkUrl(name, value, allowed);
    }

    private void requireAllowList(List<String> allowed) {
        if (allowed == null || allowed.isEmpty()) {
            throw new PaymentsException(operation + ": the connection has no allowed-return-urls; set the URLs the"
                    + " provider may send the customer back to (creating a payment needs them)");
        }
    }

    private String checkUrl(String name, String value, List<String> allowed) {
        requireAllowList(allowed);
        String problem = null;
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (value.length() > 1024) {
                problem = "is longer than 1024 characters";
            } else if (uri.getHost() == null || scheme == null) {
                problem = "must be an absolute https URL with a host";
            } else if (!scheme.equalsIgnoreCase("https")
                    && !(scheme.equalsIgnoreCase("http") && Redirects.loopbackName(uri.getHost()))) {
                problem = "must use https (http only for a loopback host)";
            } else if (uri.getUserInfo() != null || uri.getFragment() != null) {
                problem = "must not contain credentials or a fragment";
            } else if (Redirects.hasDotSegment(uri.getRawPath())) {
                problem = "must not contain '.' or '..' path segments";
            } else if (allowed.stream().noneMatch(entry -> Redirects.matches(URI.create(entry.strip()), uri))) {
                problem = "is not in the connection's allowed-return-urls";
            }
        } catch (URISyntaxException e) {
            problem = "is not a valid URL";
        }
        if (problem != null) {
            // the value is not quoted: an unparsable authority can hold a credential
            throw new PaymentsException(operation + ": parameter '" + name + "' " + problem);
        }
        return value;
    }
}
