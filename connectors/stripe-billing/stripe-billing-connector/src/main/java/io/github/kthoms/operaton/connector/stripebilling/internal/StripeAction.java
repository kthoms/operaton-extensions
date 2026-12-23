/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
// Copied from connectors/stripe (same authors, Apache-2.0; extensions may not depend on each other, SCOPE-5), adapted
// for stripe-billing
package io.github.kthoms.operaton.connector.stripebilling.internal;

import io.github.kthoms.operaton.connector.stripebilling.StripeAccountConfig;
import io.github.kthoms.operaton.connector.stripebilling.StripeAccountRegistry;
import io.github.kthoms.operaton.connector.stripebilling.StripeApiException;
import io.github.kthoms.operaton.connector.stripebilling.StripeClient;
import io.github.kthoms.operaton.connector.stripebilling.StripeException;
import io.github.kthoms.operaton.connector.stripebilling.StripeReply;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One operation on the Stripe API: its connector id, HTTP method, path, parameters and the mapping of the answer
 * to result parameters. Connectors and delegates only differ in where they take the parameters from and where
 * they put the results. Not API.
 */
public enum StripeAction {
    SUBSCRIPTION_CREATE(
            "stripe-billing-subscription-create",
            "POST",
            "/v1/subscriptions",
            null,
            null,
            f("customer", Type.STRING, true),
            f("items", Type.OBJECT, true),
            f("trialPeriodDays", Type.LONG, false),
            f("trialEnd", Type.STRING, false),
            f("defaultPaymentMethod", Type.STRING, false),
            f("collectionMethod", Type.ENUM, false, "charge_automatically", "send_invoice"),
            f("daysUntilDue", Type.LONG, false),
            f(
                    "paymentBehavior",
                    Type.ENUM,
                    false,
                    "allow_incomplete",
                    "default_incomplete",
                    "error_if_incomplete",
                    "pending_if_incomplete"),
            f("prorationBehavior", Type.ENUM, false, "create_prorations", "none", "always_invoice"),
            f("cancelAtPeriodEnd", Type.BOOLEAN, false),
            f("description", Type.STRING, false),
            f("metadata", Type.OBJECT, false)),
    SUBSCRIPTION_UPDATE(
            "stripe-billing-subscription-update",
            "POST",
            "/v1/subscriptions/{id}",
            "subscriptionId",
            params -> {
                for (String name : List.of(
                        "items",
                        "prorationBehavior",
                        "paymentBehavior",
                        "defaultPaymentMethod",
                        "cancelAtPeriodEnd",
                        "trialEnd",
                        "description",
                        "metadata",
                        "parameters")) {
                    if (params.has(name)) {
                        return;
                    }
                }
                throw new StripeException(
                        "stripe-billing-subscription-update: nothing to change; set at least one of 'items',"
                                + " 'prorationBehavior', 'paymentBehavior', 'defaultPaymentMethod', 'cancelAtPeriodEnd',"
                                + " 'trialEnd', 'description', 'metadata' or 'parameters'");
            },
            f("items", Type.OBJECT, false),
            f("prorationBehavior", Type.ENUM, false, "create_prorations", "none", "always_invoice"),
            f(
                    "paymentBehavior",
                    Type.ENUM,
                    false,
                    "allow_incomplete",
                    "default_incomplete",
                    "error_if_incomplete",
                    "pending_if_incomplete"),
            f("defaultPaymentMethod", Type.STRING, false),
            f("cancelAtPeriodEnd", Type.BOOLEAN, false),
            f("trialEnd", Type.STRING, false),
            f("description", Type.STRING, false),
            f("metadata", Type.OBJECT, false)),
    SUBSCRIPTION_CANCEL(
            "stripe-billing-subscription-cancel",
            "DELETE",
            "/v1/subscriptions/{id}",
            "subscriptionId",
            null,
            f("invoiceNow", Type.BOOLEAN, false),
            f("prorate", Type.BOOLEAN, false),
            f("cancellationDetails", Type.OBJECT, false)),
    SUBSCRIPTION_CANCEL_AT_PERIOD_END(
            "stripe-billing-subscription-cancel-at-period-end",
            "POST",
            "/v1/subscriptions/{id}",
            "subscriptionId",
            null,
            f("cancellationDetails", Type.OBJECT, false)),
    SUBSCRIPTION_RETRIEVE(
            "stripe-billing-subscription-retrieve", "GET", "/v1/subscriptions/{id}", "subscriptionId", null),
    PAYMENT_INTENT_CAPTURE(
            "stripe-billing-payment-intent-capture",
            "POST",
            "/v1/payment_intents/{id}/capture",
            "paymentIntentId",
            null,
            f("amountToCapture", Type.AMOUNT, false),
            f("finalCapture", Type.BOOLEAN, false),
            f("statementDescriptor", Type.STRING, false),
            f("metadata", Type.OBJECT, false)),
    PAYMENT_INTENT_CANCEL(
            "stripe-billing-payment-intent-cancel",
            "POST",
            "/v1/payment_intents/{id}/cancel",
            "paymentIntentId",
            null,
            f("cancellationReason", Type.ENUM, false, "duplicate", "fraudulent", "requested_by_customer", "abandoned")),
    PAYOUT_CREATE(
            "stripe-billing-payout-create",
            "POST",
            "/v1/payouts",
            null,
            null,
            f("amount", Type.AMOUNT, true),
            f("currency", Type.CURRENCY, true),
            f("description", Type.STRING, false),
            f("method", Type.ENUM, false, "standard", "instant"),
            f("sourceType", Type.ENUM, false, "card", "bank_account", "fpx"),
            f("statementDescriptor", Type.STRING, false),
            f("metadata", Type.OBJECT, false)),
    PAYOUT_RETRIEVE("stripe-billing-payout-retrieve", "GET", "/v1/payouts/{id}", "payoutId", null);

    /** Parameters every action takes. */
    public static final Set<String> COMMON = Set.of("account", "bpmnErrorOn", "idempotencyKey", "expand", "parameters");

    private static final Logger LOG = LoggerFactory.getLogger(StripeAction.class);
    private static final Pattern RESOURCE_ID = Pattern.compile("[A-Za-z0-9_\\-]{1,255}");
    private static final String CLIENT_SECRET = "client_secret";
    private static final int GENERATED_ID_LENGTH = 255;
    private static final int GENERATED_SECRET_LENGTH = 512;
    private static final Pattern CURRENCY_CODE = Pattern.compile("[a-z]{3}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[\\x21-\\x7E]{1,255}");

    private enum Type {
        STRING,
        LONG,
        BOOLEAN,
        /** A map, a list or JSON text of one, sent in bracket notation. */
        OBJECT,
        /** A currency code, sent in lower case as Stripe documents it. */
        CURRENCY,
        /** A whole amount in the smallest currency unit, greater than zero. */
        AMOUNT,
        /** One of a fixed set of texts, refused locally when it is none of them. */
        ENUM
    }

    private record Field(String name, Type type, boolean required, Set<String> allowed) {}

    private static Field f(String name, Type type, boolean required, String... allowed) {
        return new Field(name, type, required, Set.of(allowed));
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
        return method.equals("POST") || method.equals("DELETE");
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
     *   <li>object ids and the short texts Stripe generates (Subscription {@code status} and {@code collection_method},
     *       PaymentIntent {@code status}, Payout {@code status} and {@code failure_code}, enum values): at most
     *       {@value #GENERATED_ID_LENGTH} characters. The object references at <a
     *       href="https://docs.stripe.com/api/subscriptions/object">Subscription</a>, <a
     *       href="https://docs.stripe.com/api/payment_intents/object">PaymentIntent</a> and <a
     *       href="https://docs.stripe.com/api/payouts/object">Payout</a> state no maximum for these, so this is an
     *       assumption;
     *   <li>the {@code client_secret} of a PaymentIntent (capture and cancel), which is a result only when {@code
     *       includeClientSecret} is set: its object id plus {@code _secret_} plus a random token (the example has 57
     *       characters), assumed to fit {@value #GENERATED_SECRET_LENGTH}.
     * </ul>
     *
     * @param raw the parameters of the call
     * @param includeClientSecret whether the {@code client_secret} is a result (a delegate with {@code
     *     includeClientSecret})
     */
    public int longestResultText(Map<String, Object> raw, boolean includeClientSecret) {
        int longest = GENERATED_ID_LENGTH;
        if (includeClientSecret && (this == PAYMENT_INTENT_CAPTURE || this == PAYMENT_INTENT_CANCEL)) {
            longest = Math.max(longest, GENERATED_SECRET_LENGTH);
        }
        for (Field field : fields) {
            Object value = raw.get(field.name());
            if ((field.type() == Type.STRING || field.type() == Type.ENUM) && value != null) {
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
        StripeClient client = registry.account(params.string("account"));
        StripeAccountConfig account = client.config();
        String named = params.string("account");
        if (named != null && !account.getAllowedRoutingParameters().isEmpty()) {
            // a parameter can be a process variable: a variable must not pick the account that allows routing
            throw new StripeException(id + ": Stripe account '" + client.account() + "' allows money-routing"
                    + " parameters and is therefore used only as the default account; leave parameter 'account' out"
                    + " (an operator makes it the default-account)");
        }
        if (this == PAYOUT_CREATE && !account.isPayoutsEnabled()) {
            throw new StripeException(id + ": payouts are not enabled on Stripe account '" + client.account()
                    + "'; an operator switches them on with the account setting payouts-enabled=true");
        }

        String requestPath = path;
        if (idParameter != null) {
            String resourceId = params.requiredString(idParameter);
            if (!RESOURCE_ID.matcher(resourceId).matches()) {
                throw new StripeException(id + ": parameter '" + idParameter
                        + "' is not a Stripe object id (letters, digits, '_' and '-' only)");
            }
            requestPath = path.replace("{id}", URLEncoder.encode(resourceId, StandardCharsets.UTF_8));
        }
        List<Map.Entry<String, String>> form = form(params, account.getAllowedRoutingParameters(), client.account());
        if (this == PAYOUT_CREATE && account.getMaxPayoutAmount() != null) {
            long amount = params.longValue("amount"); // checked present and above zero by form()
            if (amount > account.getMaxPayoutAmount()) {
                throw new StripeException(id + ": parameter 'amount' (" + amount + ") is above max-payout-amount ("
                        + account.getMaxPayoutAmount() + ") of Stripe account '" + client.account() + "'");
            }
        }
        if (!method.equals("POST") && params.string("idempotencyKey") != null) {
            throw new StripeException(id + ": parameter 'idempotencyKey' is only for POST calls; "
                    + (method.equals("GET") ? "a read" : "Stripe ignores a key on DELETE, so this call")
                    + " sends no key");
        }
        String idempotencyKey = method.equals("POST") ? idempotencyKey(params, context) : null;

        StripeReply reply;
        CallBudget budget = client.newBudget(); // one max-call-duration for every request of this call
        try {
            reply = client.call(id, method, requestPath, form, idempotencyKey, budget);
        } catch (StripeApiException e) {
            StripeReply cancelled = alreadyCancelled(client, requestPath, e, budget);
            if (cancelled != null) {
                return result(cancelled, null);
            }
            if (e.errorKind() != null && bpmnErrorOn.contains(e.errorKind())) {
                throw new BpmnError(e.bpmnErrorCode(), e.getMessage(), e);
            }
            throw e;
        }
        return result(reply, idempotencyKey);
    }

    /**
     * The repeat of a cancel-now {@code DELETE} whose answer was lost: Stripe cancelled the subscription, and the
     * repeat is answered 404 or 400 (a {@code DELETE} has no idempotency key, so Stripe does not replay the first
     * answer). Reads the subscription: when its status is {@code canceled}, the cancellation happened and the
     * subscription is the result; otherwise the failure stands. The read shares the {@code max-call-duration} of
     * the {@code DELETE}: when less is left than one request may take, it is not sent and the failure of the
     * {@code DELETE} stands, with a suppressed note that names the setting.
     *
     * @return the answer of the read when the subscription is cancelled, else {@code null}
     * @throws StripeException the failure of the read itself, when it fails
     */
    private StripeReply alreadyCancelled(
            StripeClient client, String requestPath, StripeApiException failure, CallBudget budget) {
        if (this != SUBSCRIPTION_CANCEL || (failure.getHttpStatus() != 404 && failure.getHttpStatus() != 400)) {
            return null;
        }
        if (budget.remaining().compareTo(client.config().getRequestTimeout()) < 0) {
            failure.addSuppressed(new StripeException(id + ": the read that confirms whether the subscription is"
                    + " already cancelled was not sent: " + budget.remaining().toMillis() + " ms of max-call-duration "
                    + budget.max().toMillis() + " ms are left, less than one request-timeout"));
            LOG.warn(
                    "{}: not confirming the cancellation after HTTP {}: no time left of max-call-duration {}",
                    id,
                    failure.getHttpStatus(),
                    budget.max());
            return null;
        }
        StripeReply read;
        try {
            read = client.call(id, "GET", requestPath, List.of(), null, budget);
        } catch (StripeException readFailure) {
            // a 404 of the read confirms the failure of the DELETE; any other failure of the read is kept as
            // suppressed, so the cause is not lost
            if (!(readFailure instanceof StripeApiException api && api.getHttpStatus() == 404)) {
                failure.addSuppressed(readFailure);
            }
            return null;
        }
        if (!"canceled".equals(read.body().get("status"))) {
            return null;
        }
        LOG.info(
                "{}: Stripe answered HTTP {} to the cancellation, but the subscription is already cancelled (a repeat"
                        + " of a cancellation whose answer was lost); returning the cancelled subscription",
                id,
                failure.getHttpStatus());
        return read;
    }

    private List<Map.Entry<String, String>> form(StripeParams params, List<String> allowedRouting, String accountName) {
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
                    String code = value == null ? null : value.strip().toLowerCase(Locale.ROOT);
                    if (code != null && !CURRENCY_CODE.matcher(code).matches()) {
                        throw new StripeException(id + ": parameter '" + field.name()
                                + "' must be a three letter ISO 4217 currency code");
                    }
                    add(form, key, code);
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
                case AMOUNT -> {
                    Long value = params.longValue(field.name());
                    if (value == null && field.required()) {
                        throw new StripeException(id + ": parameter '" + field.name() + "' is required");
                    }
                    if (value != null && value <= 0) {
                        throw new StripeException(id + ": parameter '" + field.name()
                                + "' is an amount in the smallest currency unit and must be greater than zero");
                    }
                    add(form, key, value == null ? null : value.toString());
                }
                case ENUM -> {
                    String value = field.required() ? params.requiredString(field.name()) : params.string(field.name());
                    if (value != null && !field.allowed().contains(value.strip())) {
                        throw new StripeException(id + ": parameter '" + field.name() + "' must be one of "
                                + new TreeSet<>(field.allowed()));
                    }
                    add(form, key, value == null ? null : value.strip());
                }
                case OBJECT -> {
                    Object value = params.structure(field.name());
                    if (value == null && field.required()) {
                        throw new StripeException(id + ": parameter '" + field.name() + "' is required");
                    }
                    if (value != null) {
                        int from = form.size();
                        FormEncoder.flatten(id, key, value, form);
                        for (Map.Entry<String, String> entry : form.subList(from, form.size())) {
                            checkRouting(entry, allowedRouting, accountName);
                        }
                    }
                }
            }
        }
        if (this == SUBSCRIPTION_CANCEL_AT_PERIOD_END) {
            add(form, "cancel_at_period_end", "true");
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
            Map<String, String> modelled = new LinkedHashMap<>();
            fields.forEach(field -> modelled.put(FormEncoder.snake(field.name()), field.name()));
            List<Map.Entry<String, String>> more = new ArrayList<>();
            ((Map<?, ?>) extra).forEach((name, value) -> {
                if (!(name instanceof String text) || text.isBlank() || text.contains("[") || text.contains("]")) {
                    throw new StripeException(
                            id + ": a key of 'parameters' is not a plain, non-blank text without brackets");
                }
                FormEncoder.flatten(id, text, value, more);
            });
            for (Map.Entry<String, String> entry : more) {
                String field = root(entry.getKey());
                // a field with a named parameter is checked there (amount, currency, enum values); through
                // 'parameters' it would skip that check, so it is refused whether the named one is set or not
                if (modelled.containsKey(field)) {
                    throw new StripeException(id + ": 'parameters' sets '" + field
                            + "', which has the named parameter '" + modelled.get(field) + "'; use that one");
                }
                checkRouting(entry, allowedRouting, accountName);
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
     * Refuses a form entry that sets a {@link StripeAccountConfig#ROUTING_PARAMETERS money-routing field} the account
     * does not allow, at any nesting level ({@code transfer_data[destination]}, {@code items[0][on_behalf_of]}) and in
     * any letter case. The keys inside {@code metadata} are free-form names of the caller and are not read as Stripe
     * fields. The part of an allowed field is allowed with it ({@code transfer_data[destination]} when {@code
     * transfer_data} is). The message names the field, never its value.
     */
    private void checkRouting(Map.Entry<String, String> entry, List<String> allowedRouting, String accountName) {
        boolean allowedSubtree = false;
        for (String part : entry.getKey().split("[\\[\\]]")) {
            String name = part.strip().toLowerCase(Locale.ROOT);
            if (name.isEmpty()) {
                continue;
            }
            if (name.equals("metadata")) {
                return;
            }
            if (!allowedSubtree && StripeAccountConfig.ROUTING_PARAMETERS.contains(name)) {
                if (!allowedRouting.contains(name)) {
                    throw new StripeException(id + ": the call sets '" + entry.getKey() + "', which routes money"
                            + " to or from another account ('" + name + "'); Stripe account '" + accountName
                            + "' does not allow it (an operator lists it in the account setting"
                            + " allowed-routing-parameters)");
                }
                allowedSubtree = true;
            }
        }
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
