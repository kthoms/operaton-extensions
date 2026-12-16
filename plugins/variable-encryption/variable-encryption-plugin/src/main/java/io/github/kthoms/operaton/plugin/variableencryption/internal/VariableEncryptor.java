/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption.internal;

import io.github.kthoms.operaton.plugin.variableencryption.VariableEncryptionException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.variable.serializer.DefaultVariableSerializers;
import org.operaton.bpm.engine.impl.variable.serializer.NullValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.TypedValueSerializer;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializerFactory;
import org.operaton.bpm.engine.impl.variable.serializer.VariableSerializers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Everything the encrypting serializers of one engine share: the cipher, the designation policy,
 * the settings and the value memo. Created by the plugin, installed once into the engine's
 * serializer registry. Thread-safe. Not API.
 */
public final class VariableEncryptor {

    private static final Logger LOG = LoggerFactory.getLogger(VariableEncryptor.class);

    private final EnvelopeCipher cipher;
    private final VariableNamePolicy policy;
    private final boolean encryptMarkedValues;
    private final boolean allowPlaintextRead;
    private final ValueMemo memo = new ValueMemo();
    private volatile boolean armed;

    /**
     * Creates the encryptor.
     *
     * @param cipher encrypts and decrypts payloads
     * @param policy designates variables by name
     * @param encryptMarkedValues whether values tagged with {@code EncryptedVariables.encrypted} are encrypted
     * @param allowPlaintextRead whether a designated variable stored in plaintext may be read
     */
    public VariableEncryptor(
            EnvelopeCipher cipher, VariableNamePolicy policy, boolean encryptMarkedValues, boolean allowPlaintextRead) {
        this.cipher = cipher;
        this.policy = policy;
        this.encryptMarkedValues = encryptMarkedValues;
        this.allowPlaintextRead = allowPlaintextRead;
    }

    EnvelopeCipher cipher() {
        return cipher;
    }

    ValueMemo memo() {
        return memo;
    }

    boolean isDesignated(String variableName) {
        return policy.matches(variableName);
    }

    boolean encryptMarkedValues() {
        return encryptMarkedValues;
    }

    boolean allowPlaintextRead() {
        return allowPlaintextRead;
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java platform provides SHA-256", e);
        }
    }

    /**
     * Replaces the engine's serializer registry by one that wraps every serializer added to it in an encrypting
     * wrapper of the same name and type (the stored serializer name does not change, existing plaintext rows stay
     * readable), re-adds the serializers registered so far in the same order, and wraps the fallback factory.
     * Call from {@code postInit}: that is before the {@code ProcessEngineImpl} constructor registers the engine
     * with the job executor, which can start executing jobs. Serializers added afterwards are wrapped on arrival.
     *
     * @param configuration the engine configuration, during its {@code init()}
     */
    public void install(ProcessEngineConfigurationImpl configuration) {
        VariableSerializers existing = configuration.getVariableSerializers();
        if (existing instanceof EncryptingVariableSerializers installed) {
            requireThisEncryptor(installed.encryptor());
        } else {
            if (existing.getClass() != DefaultVariableSerializers.class) {
                throw new VariableEncryptionException("The engine uses its own serializer registry ("
                        + existing.getClass().getName() + "); the variable encryption plugin can only wrap the"
                        + " engine's DefaultVariableSerializers, copying a custom registry would lose its behavior");
            }
            EncryptingVariableSerializers serializers = new EncryptingVariableSerializers(this);
            int wrapped = 0;
            for (TypedValueSerializer<?> serializer : existing.getSerializers()) {
                serializers.addSerializer(serializer);
                if (!(serializer instanceof NullValueSerializer)) {
                    wrapped++;
                }
            }
            configuration.setVariableTypes(serializers);
            LOG.info(
                    "Variable encryption active: {} serializers wrapped, active key '{}', designated name patterns {}",
                    wrapped,
                    cipher.activeKeyId(),
                    policy.patterns());
        }
        VariableSerializerFactory fallback = configuration.getFallbackSerializerFactory();
        if (fallback instanceof EncryptingSerializerFactory installed) {
            requireThisEncryptor(installed.encryptor());
        } else if (fallback != null) {
            configuration.setFallbackSerializerFactory(new EncryptingSerializerFactory(fallback, this));
        }
        armed = true;
    }

    private void requireThisEncryptor(VariableEncryptor installed) {
        if (installed != this) {
            throw new VariableEncryptionException("The engine configuration already carries the encryption of another"
                    + " variable encryption plugin instance (two instances on one engine, or a configuration that is"
                    + " built twice); only one instance per engine is supported");
        }
    }

    /**
     * Checks that the registry and the fallback factory of the engine are the encrypting ones of this encryptor.
     *
     * @param configuration the engine configuration
     * @throws VariableEncryptionException if something replaced them after {@link #install}
     */
    public void verifyInstalled(ProcessEngineConfigurationImpl configuration) {
        if (!(configuration.getVariableSerializers() instanceof EncryptingVariableSerializers serializers)
                || serializers.encryptor() != this) {
            throw new VariableEncryptionException("The variable serializer registry was replaced after the variable"
                    + " encryption plugin installed itself; variables would be stored unencrypted");
        }
        VariableSerializerFactory fallback = configuration.getFallbackSerializerFactory();
        if (fallback != null
                && !(fallback instanceof EncryptingSerializerFactory factory && factory.encryptor() == this)) {
            throw new VariableEncryptionException("The fallback serializer factory ("
                    + fallback.getClass().getName() + ") was set after the variable encryption plugin installed"
                    + " itself; its variables would be stored unencrypted");
        }
    }

    /** Whether {@link #install} ran and the guard has not been disarmed. */
    boolean armed() {
        return armed;
    }

    /** Stops the command guard, so that the engine can be closed after a failed verification. */
    public void disarm() {
        armed = false;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    <T extends org.operaton.bpm.engine.variable.value.TypedValue> TypedValueSerializer<T> wrap(
            TypedValueSerializer<?> serializer) {
        return new EncryptingSerializer(serializer, this);
    }
}
