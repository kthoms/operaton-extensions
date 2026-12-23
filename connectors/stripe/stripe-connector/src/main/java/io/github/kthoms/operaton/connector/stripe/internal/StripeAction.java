/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.internal;

import io.github.kthoms.operaton.connector.stripe.StripeAccountConfig;
import io.github.kthoms.operaton.connector.stripe.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripe.StripeApiException;
import io.github.kthoms.operaton.connector.stripe.StripeClient;
import io.github.kthoms.operaton.connector.stripe.StripeException;
import io.github.kthoms.operaton.connector.stripe.StripeReply;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * One operation on the Stripe API: its connector id, HTTP method, path, parameters and the mapping of the answer
 * to result parameters. Connectors and delegates only differ in where they take the parameters from and where
 * they put the results. Not API.
 */
public enum StripeAction {
    CUSTOMER_CREATE(
            "stripe-customer-create",
            "POST",
            "/v1/customers",
            null,
            null,
            f("email", Type.STRING, false),
            f("name", Type.STRING, false),
            f("phone", Type.STRING, false),
            f("description", Type.STRING, false),
            f("paymentMethod", Type.STRING, false),
            f("address", Type.OBJECT, false),
            f("metadata", Type.OBJECT, false)),
    CUSTOMER_RETRIEVE("stripe-customer-retrieve", "GET", "/v1/customers/", "customerId", null),
    PAYMENT_INTENT_CREATE(
            "stripe-payment-intent-create",
            "POST",
            "/v1/payment_intents",
            null,
            null,
            f("amount", Type.LONG, true),
            f("currency", Type.CURRENCY, true),
            f("customer", Type.STRING, false),
            f("description", Type.STRING, false),
            f("paymentMethod", Type.STRING, false),
            f("confirm", Type.BOOLEAN, false),
            f("captureMethod", Type.STRING, false),
            f("receiptEmail", Type.STRING, false),
            f("automaticPaymentMethods", Type.AUTOMATIC_PAYMENT_METHODS, false),
            f("returnUrl", Type.REDIRECT_URL, false),
            f("offSession", Type.BOOLEAN, false),
            f("metadata", Type.OBJECT, false)),
    PAYMENT_INTENT_RETRIEVE("stripe-payment-intent-retrieve", "GET", "/v1/payment_intents/", "paymentIntentId", null),
    REFUND_CREATE(
            "stripe-refund-create",
            "POST",
            "/v1/refunds",
            null,
            params -> {
                if (params.has("paymentIntent") == params.has("charge")) {
                    throw new StripeException(
                            "stripe-refund-create: exactly one of the parameters 'paymentIntent' and 'charge' is required");
                }
            },
            f("paymentIntent", Type.STRING, false),
            f("charge", Type.STRING, false),
            f("amount", Type.LONG, false),
            f("reason", Type.STRING, false),
            f("metadata", Type.OBJECT, false)),
    CHARGE_RETRIEVE("stripe-charge-retrieve", "GET", "/v1/charges/", "chargeId", null),
    INVOICE_RETRIEVE("stripe-invoice-retrieve", "GET", "/v1/invoices/", "invoiceId", null),
    CHECKOUT_SESSION_CREATE(
            "stripe-checkout-session-create",
            "POST",
            "/v1/checkout/sessions",
            null,
            null,
            f("mode", Type.STRING, true),
            f("successUrl", Type.REDIRECT_URL, false),
            f("cancelUrl", Type.REDIRECT_URL, false),
            f("customer", Type.STRING, false),
            f("customerEmail", Type.STRING, false),
            f("clientReferenceId", Type.STRING, false),
            f("lineItems", Type.OBJECT, false),
            f("metadata", Type.OBJECT, false));

    /** Parameters every action takes. */
    public static final Set<String> COMMON = Set.of("account", "bpmnErrorOn", "idempotencyKey", "expand", "parameters");

    private static final Pattern RESOURCE_ID = Pattern.compile("[A-Za-z0-9_\\-]{1,255}");
    private static final String CLIENT_SECRET = "client_secret";
    private static final int GENERATED_ID_LENGTH = 255;
    private static final int GENERATED_URL_LENGTH = 1024;
    private static final int GENERATED_SECRET_LENGTH = 512;
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[\\x21-\\x7E]{1,255}");

    private enum Type {
        STRING,
        LONG,
        BOOLEAN,
        /** A map, a list or JSON text of one, sent in bracket notation. */
        OBJECT,
        /** A currency code, sent in lower case as Stripe documents it. */
        CURRENCY,
        /** A boolean sent as {@code automatic_payment_methods[enabled]}. */
        AUTOMATIC_PAYMENT_METHODS,
        /** A text naming a page the customer's browser is sent to; it must lie under an allowed redirect URL. */
        REDIRECT_URL
    }

    private record Field(String name, Type type, boolean required) {}

    private static Field f(String name, Type type, boolean required) {
        return new Field(name, type, required);
    }

    private final String id;
    private final String method;
    private final String path;
    private final String idParameter;
    private final Consumer<StripeParams> validation;
    private final List<Field> fields;

    StripeAction(
            String id,
            String method,
            String path,
            String idParameter,
            Consumer<StripeParams> validation,
            Field... fields) {
        this.id = id;
        this.method = method;
        this.path = path;
        this.idParameter = idParameter;
        this.validation = validation;
        this.fields = List.of(fields);
    }

    /** The connector id used in {@code operaton:connectorId}. */
    public String id() {
        return id;
    }

    /** Whether the action changes something at Stripe (a write); a repeat of a failed job then repeats the call. */
    public boolean changesStripe() {
        return method.equals("POST");
    }

    /**
     * The length of the longest text that the result of this write can hold when the whole answer
     * ({@code responseJson}) is not stored. The result copies every top-level text of Stripe's answer
     * ({@code execute}), so the bound covers every source of such a text:
     *
     * <ul>
     *   <li>the texts Stripe echoes from the call: every text parameter, and every text inside the free-form
     *       {@code parameters} map (which can set any top-level field, such as {@code description} or {@code
     *       statement_descriptor}); their length is known;
     *   <li>object ids and the short texts Stripe generates (Customer {@code invoice_prefix}, Refund {@code
     *       receipt_number}, {@code status} and enum values): at most {@value #GENERATED_ID_LENGTH} characters. The
     *       object references at <a href="https://docs.stripe.com/api/customers/object">Customer</a>, <a
     *       href="https://docs.stripe.com/api/payment_intents/object">PaymentIntent</a>, <a
     *       href="https://docs.stripe.com/api/refunds/object">Refund</a> and <a
     *       href="https://docs.stripe.com/api/checkout/sessions/object">Checkout Session</a> state no maximum for
     *       these (their examples have 8 to 60 characters), so this is an assumption;
     *   <li>the URL of a Checkout Session ({@code url}), documented without a maximum (its example has about 600
     *       characters): assumed to fit {@value #GENERATED_URL_LENGTH};
     *   <li>the {@code client_secret} of a PaymentIntent or an embedded Checkout Session, which is a result only
     *       when {@code includeClientSecret} is set: its object id plus {@code _secret_} plus a random token (the
     *       example has 57 characters), assumed to fit {@value #GENERATED_SECRET_LENGTH}.
     * </ul>
     *
     * @param raw the parameters of the call
     * @param includeClientSecret whether the {@code client_secret} is a result (a delegate with {@code
     *     includeClientSecret})
     */
    public int longestResultText(Map<String, Object> raw, boolean includeClientSecret) {
        int longest = this == CHECKOUT_SESSION_CREATE ? GENERATED_URL_LENGTH : GENERATED_ID_LENGTH;
        if (includeClientSecret && (this == PAYMENT_INTENT_CREATE || this == CHECKOUT_SESSION_CREATE)) {
            longest = Math.max(longest, GENERATED_SECRET_LENGTH);
        }
        for (Field field : fields) {
            Object value = raw.get(field.name());
            if ((field.type() == Type.STRING || field.type() == Type.REDIRECT_URL) && value != null) {
                longest = Math.max(longest, value.toString().length());
            }
        }
        Object extra = new StripeParams(id, raw).structure("parameters");
        return Math.max(longest, longestText(extra));
    }

    /** The length of the longest text in a parameter value: a text itself, or the texts in a map or a list. */
    private static int longestText(Object value) {
        if (value instanceof Map<?, ?> map) {
            return map.values().stream()
                    .mapToInt(StripeAction::longestText)
                    .max()
                    .orElse(0);
        }
        if (value instanceof List<?> list) {
            return list.stream().mapToInt(StripeAction::longestText).max().orElse(0);
        }
        return value instanceof CharSequence text ? text.length() : 0;
    }

    /** The names of all parameters of this action, common ones included. */
    public Set<String> parameterNames() {
        Set<String> names = new TreeSet<>(COMMON);
        fields.forEach(field -> names.add(field.name()));
        if (idParameter != null) {
            names.add(idParameter);
        }
        return names;
    }

    /**
     * Runs the action.
     *
     * @param raw the parameters
     * @param strict whether a parameter that is not known fails the call (connectors); delegates read the
     *     execution's local variables, which can hold others
     * @param context where the call is made, to derive the idempotency key of a write
     * @return the result parameters: every top-level scalar of Stripe's answer under its camel-case name, plus
     *     {@code requestId}, {@code idempotencyKey} (writes), {@code idempotentReplayed}, {@code httpStatus} and
     *     {@code responseJson}
     * @throws BpmnError when Stripe rejects the call with a failure that {@code bpmnErrorOn} selects
     * @throws StripeException for every other failure
     */
    public Map<String, Object> execute(
            StripeAccountRegistry registry,
            Map<String, Object> raw,
            boolean strict,
            Set<String> extraNames,
            CallContext context) {
        StripeParams params = new StripeParams(id, raw);
        if (strict) {
            Set<String> known = new HashSet<>(parameterNames());
            known.addAll(extraNames);
            for (String name : raw.keySet()) {
                if (!known.contains(name)) {
                    throw new StripeException(
                            id + ": unknown parameter '" + name + "'; known parameters: " + new TreeSet<>(known));
                }
            }
        }
        Set<String> bpmnErrorOn = bpmnErrorOn(params);
        String named = params.string("account");
        StripeClient client = registry.account(named);
        if (named != null && !client.config().getAllowedRoutingParameters().isEmpty()) {
            // a parameter can be a process variable: a variable must not pick the account that allows routing
            throw new StripeException(id + ": Stripe account '" + client.account() + "' allows money-routing"
                    + " parameters and is therefore used only as the default account; leave parameter 'account' out"
                    + " (an operator makes it the default-account)");
        }

        String requestPath = path;
        if (idParameter != null) {
            String resourceId = params.requiredString(idParameter);
            if (!RESOURCE_ID.matcher(resourceId).matches()) {
                throw new StripeException(id + ": parameter '" + idParameter
                        + "' is not a Stripe object id (letters, digits, '_' and '-' only)");
            }
            requestPath = path + URLEncoder.encode(resourceId, StandardCharsets.UTF_8);
        }
        List<Map.Entry<String, String>> form = form(params, client);
        if (!method.equals("POST") && params.string("idempotencyKey") != null) {
            throw new StripeException(id + ": parameter 'idempotencyKey' is only for writes; a read sends no key");
        }
        String idempotencyKey = method.equals("POST") ? idempotencyKey(params, context) : null;

        StripeReply reply;
        try {
            reply = client.call(id, method, requestPath, form, idempotencyKey);
        } catch (StripeApiException e) {
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
        return result(reply, idempotencyKey);
    }

    private List<Map.Entry<String, String>> form(StripeParams params, StripeClient client) {
        StripeAccountConfig account = client.config();
        List<Map.Entry<String, String>> form = new ArrayList<>();
        if (validation != null) {
            validation.accept(params);
        }
        for (Field field : fields) {
            String key = FormEncoder.snake(field.name());
            switch (field.type()) {
                case STRING -> {
                    String value = field.required() ? params.requiredString(field.name()) : params.string(field.name());
                    add(form, key, value);
                }
                case CURRENCY -> {
                    String value = field.required() ? params.requiredString(field.name()) : params.string(field.name());
                    add(form, key, value == null ? null : value.strip().toLowerCase(Locale.ROOT));
                }
                case LONG -> {
                    Long value = params.longValue(field.name());
                    if (value == null && field.required()) {
                        throw new StripeException(id + ": parameter '" + field.name() + "' is required");
                    }
                    add(form, key, value == null ? null : value.toString());
                }
                case BOOLEAN -> {
                    Boolean value = params.bool(field.name());
                    add(form, key, value == null ? null : value.toString());
                }
                case REDIRECT_URL -> {
                    String value = params.string(field.name());
                    if (value != null) {
                        checkRedirect("parameter '" + field.name() + "'", value, account, client.account());
                    }
                    add(form, key, value);
                }
                case AUTOMATIC_PAYMENT_METHODS -> {
                    Boolean value = params.bool(field.name());
                    add(form, key + "[enabled]", value == null ? null : value.toString());
                }
                case OBJECT -> {
                    Object value = params.structure(field.name());
                    if (value != null) {
                        int from = form.size();
                        FormEncoder.flatten(id, key, value, form);
                        if (!field.name().equals("metadata")) {
                            for (Map.Entry<String, String> entry : form.subList(from, form.size())) {
                                checkRouting(entry, account, client.account());
                            }
                        }
                    }
                }
            }
        }
        List<String> expand = params.stringList("expand");
        for (int i = 0; i < expand.size(); i++) {
            form.add(new AbstractMap.SimpleImmutableEntry<>("expand[" + i + "]", expand.get(i)));
        }
        Object extra = params.structure("parameters");
        if (extra != null) {
            if (!(extra instanceof Map)) {
                throw new StripeException(id + ": parameter 'parameters' must be a map or a JSON object");
            }
            Set<String> given = new HashSet<>();
            form.forEach(entry -> given.add(entry.getKey()));
            List<Map.Entry<String, String>> more = new ArrayList<>();
            ((Map<?, ?>) extra).forEach((name, value) -> {
                if (!(name instanceof String text) || text.isBlank() || text.contains("[") || text.contains("]")) {
                    throw new StripeException(
                            id + ": a key of 'parameters' is not a plain, non-blank text without brackets");
                }
                FormEncoder.flatten(id, text, value, more);
            });
            for (Map.Entry<String, String> entry : more) {
                checkRouting(entry, account, client.account());
                for (String named : given) {
                    if (overlaps(entry.getKey(), named)) {
                        throw new StripeException(id + ": 'parameters' sets '" + entry.getKey() + "', which overlaps '"
                                + named + "' set by a named parameter; set it in one place");
                    }
                }
            }
            form.addAll(more);
        }
        return form;
    }

    /**
     * Refuses a {@code parameters} entry that sets a {@link StripeAccountConfig#ROUTING_PARAMETERS money-routing
     * field} the account does not allow, at any nesting level ({@code transfer_data[destination]}, {@code
     * payment_intent_data[transfer_data][destination]}) and in any letter case, and checks a {@link
     * StripeAccountConfig#REDIRECT_PARAMETERS redirect field} against the allowed redirect URLs. The keys inside
     * {@code metadata} are free-form names of the caller and are not read as Stripe fields. The messages name the
     * field, never its value.
     */
    private void checkRouting(Map.Entry<String, String> entry, StripeAccountConfig account, String accountName) {
        boolean allowedSubtree = false;
        for (String segment : segments(entry.getKey())) {
            String name = segment.strip().toLowerCase(Locale.ROOT);
            if (name.equals("metadata")) {
                return;
            }
            // the parts of a routing field the account allows are allowed with it (transfer_data[destination])
            if (!allowedSubtree && StripeAccountConfig.ROUTING_PARAMETERS.contains(name)) {
                if (!account.getAllowedRoutingParameters().contains(name)) {
                    throw new StripeException(id + ": 'parameters' sets '" + entry.getKey() + "', which routes money"
                            + " to or from another account ('" + name + "'); Stripe account '" + accountName + "' does"
                            + " not allow it (an operator lists it in the account setting allowed-routing-parameters)");
                }
                allowedSubtree = true;
            }
            if (StripeAccountConfig.REDIRECT_PARAMETERS.contains(name)) {
                checkRedirect("'parameters' entry '" + entry.getKey() + "'", entry.getValue(), account, accountName);
            }
        }
    }

    private void checkRedirect(String what, String url, StripeAccountConfig account, String accountName) {
        if (!RedirectUrls.isAllowed(url, account.getAllowedRedirectUrls())) {
            throw new StripeException(id + ": " + what + " is not an https URL under one of the allowed redirect URLs"
                    + " of Stripe account '" + accountName + "' (an operator lists them in the account setting"
                    + " allowed-redirect-urls; user info, encoded hosts and dot segments are refused)");
        }
    }

    /** The names in a form key: {@code transfer_data}, {@code destination} for {@code transfer_data[destination]}. */
    private static List<String> segments(String key) {
        List<String> names = new ArrayList<>();
        for (String part : key.split("[\\[\\]]")) {
            if (!part.isEmpty()) {
                names.add(part);
            }
        }
        return names;
    }

    /**
     * Whether two form keys address the same field or one lies inside the other ({@code metadata} and {@code
     * metadata[order]}, {@code expand[0]} and {@code expand[0]}), so that sending both would merge or clash.
     */
    private static boolean overlaps(String a, String b) {
        return a.equals(b) || a.startsWith(b + "[") || b.startsWith(a + "[") || root(a).equals(root(b));
    }

    /** The top-level field of a form key: {@code metadata} for {@code metadata[order]}. */
    private static String root(String key) {
        int bracket = key.indexOf('[');
        return bracket < 0 ? key : key.substring(0, bracket);
    }

    private static void add(List<Map.Entry<String, String>> form, String key, String value) {
        if (value != null) {
            form.add(new AbstractMap.SimpleImmutableEntry<>(key, value));
        }
    }

    private String idempotencyKey(StripeParams params, CallContext context) {
        String explicit = params.string("idempotencyKey");
        if (explicit != null) {
            if (!IDEMPOTENCY_KEY.matcher(explicit).matches()) {
                throw new StripeException(
                        id + ": parameter 'idempotencyKey' must be 1 to 255 printable ASCII characters without spaces");
            }
            return explicit;
        }
        String missing = context.missingKeyReason();
        if (missing != null) {
            throw new StripeException(id + ": " + missing + ", or set the parameter 'idempotencyKey'");
        }
        return context.idempotencyKey();
    }

    private Set<String> bpmnErrorOn(StripeParams params) {
        Set<String> kinds = new LinkedHashSet<>();
        for (String kind : params.stringList("bpmnErrorOn")) {
            String normalized = kind.toUpperCase(Locale.ROOT);
            if (!StripeApiException.ERROR_KINDS.contains(normalized)) {
                throw new StripeException(id + ": parameter 'bpmnErrorOn' has an unknown value; allowed: "
                        + new TreeSet<>(StripeApiException.ERROR_KINDS));
            }
            kinds.add(normalized);
        }
        return kinds;
    }

    private static Map<String, Object> result(StripeReply reply, String idempotencyKey) {
        Map<String, Object> result = new LinkedHashMap<>();
        reply.body().forEach((name, value) -> {
            if (value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                result.put(FormEncoder.camel(name), value instanceof CharSequence chars ? chars.toString() : value);
            }
        });
        result.put("httpStatus", reply.status());
        result.put("requestId", reply.requestId());
        if (idempotencyKey != null) {
            result.put("idempotencyKey", idempotencyKey);
        }
        result.put("idempotentReplayed", reply.idempotentReplayed());
        result.put(
                "responseJson",
                containsClientSecret(reply.body()) ? Json.write(withoutClientSecret(reply.body())) : reply.json());
        return result;
    }

    /**
     * Whether a {@code client_secret} (a payment intent's or a checkout session's credential for the customer's
     * browser) occurs anywhere in the answer, top level or in an expanded object.
     */
    private static boolean containsClientSecret(Object value) {
        if (value instanceof Map<?, ?> map) {
            if (map.containsKey(CLIENT_SECRET)) {
                return true;
            }
            return map.values().stream().anyMatch(StripeAction::containsClientSecret);
        }
        if (value instanceof List<?> list) {
            return list.stream().anyMatch(StripeAction::containsClientSecret);
        }
        return false;
    }

    /**
     * A copy of the answer without any {@code client_secret}, for {@code responseJson}: the whole answer is often
     * stored as a variable, where Cockpit and the history show it. The secret is only available as the result
     * {@code clientSecret}, which has to be mapped (or, for a delegate, asked for) on purpose.
     */
    private static Object withoutClientSecret(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new LinkedHashMap<>();
            map.forEach((name, item) -> {
                if (!CLIENT_SECRET.equals(name)) {
                    copy.put(name, withoutClientSecret(item));
                }
            });
            return copy;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(StripeAction::withoutClientSecret).toList();
        }
        return value;
    }
}
