/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretLeakException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.interceptor.Session;
import org.operaton.bpm.engine.impl.variable.serializer.NullValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.TypedValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.ValueFields;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializerFactory;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializers;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Refuses to store a secret value in a variable. It wraps every variable serializer of the engine (and the
 * fallback serializer factory of the Spin plugin); a wrapped serializer first writes the value into a scratch
 * record, compares the stored text and bytes with the known secret values, and only then writes into the real
 * variable. A match throws {@link SecretLeakException}, so nothing reaches the variable, its history or the
 * database, and the command fails.
 *
 * <p>Known secret values: those resolved in the running command (never the cache, so that a command which resolved
 * nothing cannot probe for secrets). A value matches a secret
 * when it is equal to it, or, for secrets of at least {@value #MIN_CONTAINED_LENGTH} characters, when it contains
 * it (in the text columns, or as UTF-8 bytes in the byte array: strings, JSON, XML, serialized objects, files).
 * The refusal does not say which secret matched.
 * Transient values are never stored and are not checked.
 *
 * <p>Thread-safe: no mutable state.
 */
public final class LeakGuard {

    /** Secrets shorter than this are only matched as the whole value, to avoid false alarms on short text. */
    public static final int MIN_CONTAINED_LENGTH = 8;

    private static final Logger LOG = LoggerFactory.getLogger(LeakGuard.class);

    /** Creates the guard. */
    public LeakGuard() {
        // stateless: the known secrets are those of the running command's session
    }

    /**
     * Wraps the serializers of the engine. Called in {@code postInit}: the serializers of the engine and of plugins
     * that register them in {@code preInit} (Spin) exist then, and the job executor has not started, so no job can
     * store a variable before the check is in place.
     *
     * @param configuration the engine configuration
     * @return the names of the wrapped serializers
     */
    public Set<String> install(ProcessEngineConfigurationImpl configuration) {
        VariableSerializers serializers = configuration.getVariableSerializers();
        List<TypedValueSerializer<?>> current = serializers.getSerializers();
        Set<String> wrapped = new LinkedHashSet<>();
        for (int index = 0; index < current.size(); index++) {
            TypedValueSerializer<?> serializer = current.get(index);
            if (serializer instanceof LeakGuardSerializer<?> || serializer instanceof NullValueSerializer) {
                continue;
            }
            serializers.removeSerializer(serializer);
            serializers.addSerializer(wrap(serializer), index);
            wrapped.add(serializer.getName());
        }
        VariableSerializerFactory fallback = configuration.getFallbackSerializerFactory();
        if (fallback != null && !(fallback instanceof LeakGuardSerializerFactory)) {
            configuration.setFallbackSerializerFactory(new LeakGuardSerializerFactory(fallback, this));
        }
        LOG.debug("Secret leak check installed on {} variable serializers", wrapped.size());
        return wrapped;
    }

    /**
     * Wraps serializers that plugins registered after {@link #install} ({@code postInit} of a later plugin). A
     * serializer with the name of one that is already checked is a decorator around the check (the Variable
     * Encryption Plugin's, for example) and stays as it is.
     *
     * @param configuration the engine configuration
     * @param checked the names {@link #install} wrapped
     * @return the names wrapped now
     */
    public Set<String> installLate(ProcessEngineConfigurationImpl configuration, Set<String> checked) {
        VariableSerializers serializers = configuration.getVariableSerializers();
        List<TypedValueSerializer<?>> current = serializers.getSerializers();
        Set<String> late = new LinkedHashSet<>();
        for (int index = 0; index < current.size(); index++) {
            TypedValueSerializer<?> serializer = current.get(index);
            if (serializer instanceof LeakGuardSerializer<?>
                    || serializer instanceof NullValueSerializer
                    || checked.contains(serializer.getName())) {
                continue;
            }
            serializers.removeSerializer(serializer);
            serializers.addSerializer(wrap(serializer), index);
            late.add(serializer.getName());
        }
        VariableSerializerFactory fallback = configuration.getFallbackSerializerFactory();
        if (fallback != null && !(fallback instanceof LeakGuardSerializerFactory)) {
            configuration.setFallbackSerializerFactory(new LeakGuardSerializerFactory(fallback, this));
            late.add("fallback serializer factory");
        }
        if (!late.isEmpty()) {
            LOG.warn(
                    "Variable serializers {} were registered after the secrets provider plugin and are checked only"
                            + " from now on; register the plugin that adds them before the secrets provider plugin",
                    late);
        }
        return late;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    TypedValueSerializer<?> wrap(TypedValueSerializer<?> serializer) {
        return new LeakGuardSerializer(serializer, this);
    }

    /**
     * Writes a value through {@code serializer}, unless it holds a secret.
     *
     * @param serializer the wrapped serializer
     * @param value the value
     * @param target the variable's fields
     * @param <T> the value type
     * @throws SecretLeakException when the value holds a known secret
     */
    <T extends TypedValue> void write(TypedValueSerializer<T> serializer, T value, ValueFields target) {
        if (value.isTransient()) {
            serializer.writeValue(value, target);
            return;
        }
        Map<String, String> secrets = knownSecrets();
        if (!secrets.isEmpty()) {
            ScratchFields scratch = new ScratchFields(target.getName());
            serializer.writeValue(value, scratch);
            if (holdsSecret(scratch, secrets.keySet())) {
                String variable = target.getName() == null ? "(a variable value)" : "'" + target.getName() + "'";
                // the message does not say which secret matched: it must not confirm a guess
                throw new SecretLeakException("Variable " + variable + " would store a secret value. Secret values are"
                        + " never stored in variables or history: use secret(...) in the expression that needs the"
                        + " value, or in an input parameter of the activity that uses it (such an input parameter"
                        + " becomes a transient variable)");
            }
        }
        serializer.writeValue(value, target);
    }

    /**
     * The secret values to compare with: only the values resolved in the running command. Cached values are not
     * compared: a command that resolved no secret (a REST call, a form submit) must not learn from a refusal whether
     * its input matches a secret.
     */
    Map<String, String> knownSecrets() {
        return resolvedInThisCommand();
    }

    /**
     * The values resolved by {@code secret(...)} in the running command.
     *
     * @return value to name; empty outside a command or when nothing was resolved
     */
    static Map<String, String> resolvedInThisCommand() {
        CommandContext commandContext = CommandContexts.current();
        if (commandContext != null) {
            // read without opening: a session that does not exist resolved nothing
            Session session = commandContext.getSessions().get(SecretsSession.class);
            if (session instanceof SecretsSession secretsSession) {
                return secretsSession.resolvedValuesToNames();
            }
        }
        return Map.of();
    }

    private static boolean holdsSecret(ScratchFields fields, Collection<String> secrets) {
        for (String value : secrets) {
            if (matches(fields.getTextValue(), value)
                    || matches(fields.getTextValue2(), value)
                    || matches(fields.getByteArrayValue(), value)
                    || (fields.getLongValue() != null && value.equals(String.valueOf(fields.getLongValue())))
                    || (fields.getDoubleValue() != null && value.equals(String.valueOf(fields.getDoubleValue())))) {
                return true;
            }
        }
        return false;
    }

    static boolean matches(String stored, String secret) {
        if (stored == null) {
            return false;
        }
        return stored.equals(secret) || (secret.length() >= MIN_CONTAINED_LENGTH && stored.contains(secret));
    }

    static boolean matches(byte[] stored, String secret) {
        if (stored == null) {
            return false;
        }
        byte[] needle = secret.getBytes(StandardCharsets.UTF_8);
        if (secret.length() < MIN_CONTAINED_LENGTH) {
            return Arrays.equals(stored, needle);
        }
        return indexOf(stored, needle) >= 0;
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        outer:
        for (int start = 0; start <= haystack.length - needle.length; start++) {
            for (int offset = 0; offset < needle.length; offset++) {
                if (haystack[start + offset] != needle[offset]) {
                    continue outer;
                }
            }
            return start;
        }
        return -1;
    }

    /** An in-memory record the wrapped serializer writes into before the check. */
    private static final class ScratchFields implements ValueFields {

        private final String name;
        private String textValue;
        private String textValue2;
        private Long longValue;
        private Double doubleValue;
        private byte[] byteArrayValue;

        ScratchFields(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getTextValue() {
            return textValue;
        }

        @Override
        public void setTextValue(String textValue) {
            this.textValue = textValue;
        }

        @Override
        public String getTextValue2() {
            return textValue2;
        }

        @Override
        public void setTextValue2(String textValue2) {
            this.textValue2 = textValue2;
        }

        @Override
        public Long getLongValue() {
            return longValue;
        }

        @Override
        public void setLongValue(Long longValue) {
            this.longValue = longValue;
        }

        @Override
        public Double getDoubleValue() {
            return doubleValue;
        }

        @Override
        public void setDoubleValue(Double doubleValue) {
            this.doubleValue = doubleValue;
        }

        @Override
        public byte[] getByteArrayValue() {
            return byteArrayValue;
        }

        @Override
        public void setByteArrayValue(byte[] bytes) {
            this.byteArrayValue = bytes;
        }
    }
}
