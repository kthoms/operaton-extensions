/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.EvaluationContext;
import dev.openfeature.sdk.ImmutableContext;
import dev.openfeature.sdk.ImmutableStructure;
import dev.openfeature.sdk.Structure;
import dev.openfeature.sdk.Value;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Evaluates a flag of one engine through the OpenFeature client of that engine, typed by the default value, with an
 * evaluation context built from the current execution. Uses public Operaton API only. Immutable after construction
 * and thread-safe (the OpenFeature client is). {@link ContextAttributes} decides what of the built-in attributes is sent.
 */
final class FlagEvaluator {

    static final String BUSINESS_KEY = "businessKey";
    static final String PROCESS_DEFINITION_KEY = "processDefinitionKey";
    static final String PROCESS_DEFINITION_ID = "processDefinitionId";
    static final String PROCESS_INSTANCE_ID = "processInstanceId";
    static final String TENANT_ID = "tenantId";
    /** Attribute names the plugin sets itself; a configured variable may not use them. */
    static final List<String> RESERVED_ATTRIBUTES =
            List.of(BUSINESS_KEY, PROCESS_DEFINITION_KEY, PROCESS_DEFINITION_ID, PROCESS_INSTANCE_ID, TENANT_ID);

    private static final String PREFIX = "feature-flags: ";

    /** Maximum nesting of maps and lists in a value, as the other JSON depth limits of this repository. */
    static final int MAX_DEPTH = 64;

    private static final Logger LOG = LoggerFactory.getLogger(FlagEvaluator.class);

    private final Client client;
    private final List<String> contextVariables;
    private final ContextAttributes contextAttributes;

    FlagEvaluator(Client client, List<String> contextVariables, ContextAttributes contextAttributes) {
        this.client = Objects.requireNonNull(client, "client");
        this.contextVariables = List.copyOf(contextVariables);
        this.contextAttributes = Objects.requireNonNull(contextAttributes, "contextAttributes");
    }

    /**
     * Evaluates {@code key}. The type of the default selects the flag type: {@code Boolean}; {@code String};
     * {@code Integer}, {@code Short}, {@code Byte} and {@code Long} (32-bit integer flags, the result has the type of
     * the default); {@code Double}, {@code Float} and {@code BigDecimal} (double flags); {@code Map} and {@code List}
     * (object flags, the result is a {@code Map} or {@code List}).
     *
     * @param execution the current execution, or {@code null} outside of one (the context is then empty)
     * @param processDefinitionKey the key of the execution's process definition, or {@code null} outside of one
     * @throws ProcessEngineException for a blank key, a {@code null} or unsupported default and a context variable
     *     that OpenFeature cannot carry; a failing provider is not an error, see {@link FlagLogHook}
     */
    Object evaluate(String key, Object defaultValue, DelegateExecution execution, String processDefinitionKey) {
        if (key == null || key.isBlank()) {
            throw new ProcessEngineException(PREFIX + "flag() needs a flag key, got '" + key + "'");
        }
        if (defaultValue == null) {
            throw new ProcessEngineException(PREFIX + "flag('" + key + "', default) needs a default value: its type "
                    + "selects the flag type (boolean, string, number, map or list)");
        }
        EvaluationContext context = context(execution, processDefinitionKey);
        if (defaultValue instanceof Boolean value) {
            return client.getBooleanDetails(key, value, context).getValue();
        }
        if (defaultValue instanceof String value) {
            return client.getStringDetails(key, value, context).getValue();
        }
        if (defaultValue instanceof Integer || defaultValue instanceof Short || defaultValue instanceof Byte) {
            return client.getIntegerDetails(key, ((Number) defaultValue).intValue(), context)
                    .getValue();
        }
        if (defaultValue instanceof Long value) {
            if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                throw new ProcessEngineException(PREFIX + "flag('" + key + "', " + value + ") is outside the 32-bit "
                        + "integer range of OpenFeature number flags; use a decimal default such as " + value + ".0");
            }
            return client.getIntegerDetails(key, value.intValue(), context)
                    .getValue()
                    .longValue();
        }
        if (defaultValue instanceof Double || defaultValue instanceof Float || defaultValue instanceof BigDecimal) {
            return client.getDoubleDetails(key, ((Number) defaultValue).doubleValue(), context)
                    .getValue();
        }
        if (defaultValue instanceof Map || defaultValue instanceof List) {
            Value fallback = toValue("the default of flag '" + key + "'", defaultValue);
            Value result = client.getObjectDetails(key, fallback, context).getValue();
            try {
                return toJava(result);
            } catch (ProcessEngineException e) {
                // The provider's value is the provider's data, so this is the provider-error path: the default and a
                // WARN (no values in it), as for any other failed evaluation.
                LOG.warn(
                        "feature-flags: evaluating flag '{}' failed, the default value is used: the provider's "
                                + "value cannot be converted: {}",
                        key,
                        e.getMessage());
                return defaultValue;
            }
        }
        throw new ProcessEngineException(PREFIX + "flag('" + key + "', default): a default of type "
                + defaultValue.getClass().getName()
                + " selects no flag type; use a boolean, string, number, map or list");
    }

    private EvaluationContext context(DelegateExecution execution, String processDefinitionKey) {
        if (execution == null) {
            return ImmutableContext.EMPTY;
        }
        Map<String, Value> attributes = new LinkedHashMap<>();
        String businessKey = null;
        if (contextAttributes != ContextAttributes.NONE) {
            businessKey = send(execution.getProcessBusinessKey());
            putText(attributes, BUSINESS_KEY, businessKey);
            putText(attributes, PROCESS_DEFINITION_ID, send(execution.getProcessDefinitionId()));
            putText(attributes, PROCESS_INSTANCE_ID, send(execution.getProcessInstanceId()));
            putText(attributes, TENANT_ID, send(execution.getTenantId()));
            putText(attributes, PROCESS_DEFINITION_KEY, send(processDefinitionKey));
        }
        for (String name : contextVariables) {
            Object value = execution.getVariable(name);
            if (value != null) {
                attributes.put(name, toValue("process variable '" + name + "'", value));
            }
        }
        return new ImmutableContext(businessKey, attributes);
    }

    /** The text as it goes to the provider: as it is, or its SHA-256 for {@link ContextAttributes#HASHED}. */
    private String send(String text) {
        if (text == null || contextAttributes == ContextAttributes.ALL) {
            return text;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(PREFIX + "SHA-256 is not available in this JVM", e);
        }
    }

    private static void putText(Map<String, Value> attributes, String name, String value) {
        if (value != null) {
            attributes.put(name, new Value(value));
        }
    }

    static Value toValue(String what, Object object) {
        return toValue(what, object, 0);
    }

    /** {@code depth} is the number of maps and lists around {@code object}; a self-containing value ends here too. */
    private static Value toValue(String what, Object object, int depth) {
        if (object instanceof Boolean value) {
            return new Value(value);
        }
        if (object instanceof String value) {
            return new Value(value);
        }
        if (object instanceof Integer || object instanceof Short || object instanceof Byte) {
            return new Value(((Number) object).intValue());
        }
        if (object instanceof Long value) {
            return new Value(value);
        }
        if (object instanceof Double || object instanceof Float || object instanceof BigDecimal) {
            return new Value(((Number) object).doubleValue());
        }
        if (object instanceof Date value) {
            return new Value(value.toInstant());
        }
        if (object instanceof Instant value) {
            return new Value(value);
        }
        if ((object instanceof Map || object instanceof List) && depth >= MAX_DEPTH) {
            throw new ProcessEngineException(PREFIX + what + " is nested more than " + MAX_DEPTH
                    + " levels deep (or contains itself); OpenFeature context and flag values must be a finite tree");
        }
        if (object instanceof Map<?, ?> map) {
            Map<String, Value> entries = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String name)) {
                    throw new ProcessEngineException(
                            PREFIX + what + " is a map with a key that is not text: " + entry.getKey());
                }
                entries.put(
                        name,
                        entry.getValue() == null
                                ? new Value()
                                : toValue(what + "." + name, entry.getValue(), depth + 1));
            }
            return new Value(new ImmutableStructure(entries));
        }
        if (object instanceof List<?> list) {
            List<Value> items = new ArrayList<>(list.size());
            for (Object item : list) {
                items.add(item == null ? new Value() : toValue(what + "[]", item, depth + 1));
            }
            return new Value(items);
        }
        throw new ProcessEngineException(
                PREFIX + what + " has the type " + object.getClass().getName()
                        + ", which OpenFeature cannot carry; use boolean, string, number, date, map or list");
    }

    static Object toJava(Value value) {
        return toJava(value, 0);
    }

    private static Object toJava(Value value, int depth) {
        if (value == null || value.isNull()) {
            return null;
        }
        if ((value.isStructure() || value.isList()) && depth >= MAX_DEPTH) {
            throw new ProcessEngineException(PREFIX + "a flag value is nested more than " + MAX_DEPTH + " levels deep");
        }
        if (value.isStructure()) {
            Structure structure = value.asStructure();
            Map<String, Object> map = new LinkedHashMap<>();
            structure.asMap().forEach((name, entry) -> map.put(name, toJava(entry, depth + 1)));
            return map;
        }
        if (value.isList()) {
            List<Object> list = new ArrayList<>();
            value.asList().forEach(entry -> list.add(toJava(entry, depth + 1)));
            return list;
        }
        return value.asObject();
    }
}
