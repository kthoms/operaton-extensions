/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.variableencryption;

import io.github.kthoms.operaton.plugin.variableencryption.internal.EnvelopeCipher;
import io.github.kthoms.operaton.plugin.variableencryption.internal.InstallationGuardInterceptor;
import io.github.kthoms.operaton.plugin.variableencryption.internal.VariableEncryptor;
import io.github.kthoms.operaton.plugin.variableencryption.internal.VariableNamePolicy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;

/**
 * Process engine plugin that encrypts selected process variables at rest (AES-256-GCM) and
 * decrypts them transparently when they are read through the engine API.
 *
 * <p>It wraps the engine's variable serializers, so every place the engine persists a variable
 * value is covered: the runtime table, the historic variable instances and the historic variable
 * updates (the history is a copy of the runtime columns, so it holds the same ciphertext). Which
 * variables are encrypted is decided by <em>name</em> ({@link #setVariableNames(Collection)}) and
 * by <em>tag</em> ({@link EncryptedVariables#encrypted(org.operaton.bpm.engine.variable.value.TypedValue)}).
 * See the README for exactly what is and is not covered.
 *
 * <p>Register it as a {@code processEnginePlugin}; configure before the engine is built. Exactly one
 * key source is required: {@link #setKeyProvider(KeyProvider)}, {@link #setKeys(Map) keys} with
 * {@link #setActiveKeyId(String) activeKeyId}, or {@link #setKeyStore(String) keyStore} with
 * {@link #setKeyStorePassword(String) keyStorePassword} and {@code activeKeyId}. Invalid
 * configuration fails engine startup with a {@link VariableEncryptionException}.
 *
 * <p>The plugin installs itself in {@code postInit}, before the job executor can run a job, and replaces the
 * serializer registry by one that wraps every serializer added to it, so serializers registered by other plugins
 * (Spin) are wrapped on arrival. An internal installer is appended to the top-level plugin list, so the installation runs after the
 * {@code postInit} of every other plugin, whether this plugin is listed at top level or inside a composite. One plugin instance serves one engine at a time. Thread-safety:
 * configure before the engine is built; afterwards the instance is safe for concurrent use.
 */
public class VariableEncryptionPlugin extends AbstractProcessEnginePlugin {

    private KeyProvider keyProvider;
    private Map<String, String> keys = Map.of();
    private String activeKeyId;
    private String keyStore;
    private String keyStoreType = "PKCS12";
    private String keyStorePassword;
    private List<String> variableNames = List.of();
    private boolean encryptMarkedValues = true;
    private boolean allowPlaintextRead = false;

    private volatile VariableEncryptor encryptor;

    /**
     * Uses this key provider (for example one backed by a KMS). Takes precedence over every other key setting,
     * which must then be left unset.
     */
    public void setKeyProvider(KeyProvider keyProvider) {
        this.keyProvider = keyProvider;
    }

    /**
     * Static keys: key id to Base64 encoded 32 byte key, or {@code env:NAME} to read the key from the
     * environment variable {@code NAME}. Requires {@link #setActiveKeyId(String)}.
     */
    public void setKeys(Map<String, String> keys) {
        this.keys = keys == null ? Map.of() : new LinkedHashMap<>(keys);
    }

    /**
     * {@link #setKeys} for {@code bpm-platform.xml}, which can only pass text (the engine converts only int, long,
     * float and boolean properties): one {@code keyId=value} per line.
     */
    public void setKeysLines(String lines) {
        setKeys(PropertyText.lines("keysLines", lines));
    }

    /** The id of the key that encrypts new values (static keys and key store); all other keys only decrypt. */
    public void setActiveKeyId(String activeKeyId) {
        this.activeKeyId = activeKeyId;
    }

    /** Path of a JCE key store file whose secret key entries (alias = key id) are the keys. */
    public void setKeyStore(String keyStore) {
        this.keyStore = keyStore;
    }

    /** Key store type, default {@code PKCS12}. */
    public void setKeyStoreType(String keyStoreType) {
        this.keyStoreType = keyStoreType;
    }

    /** Key store (and key) password, or {@code env:NAME} to read it from the environment variable {@code NAME}. */
    public void setKeyStorePassword(String keyStorePassword) {
        this.keyStorePassword = keyStorePassword;
    }

    /**
     * Names of the variables to encrypt: globs ({@code iban}, {@code applicant*}, {@code ?secret}) or, with the
     * prefix {@code regex:}, regular expressions; each must match the whole name. Default: none (only
     * tagged values are encrypted).
     */
    public void setVariableNames(Collection<String> variableNames) {
        this.variableNames = variableNames == null ? List.of() : new ArrayList<>(variableNames);
    }

    /**
     * {@link #setVariableNames} for {@code bpm-platform.xml}: one glob or {@code regex:} pattern per line (a regular
     * expression may contain commas, so the list is not comma-separated).
     */
    public void setVariableNamesLines(String lines) {
        setVariableNames(PropertyText.items("variableNamesLines", lines));
    }

    /** Whether values tagged with {@link EncryptedVariables} are encrypted; default {@code true}. */
    public void setEncryptMarkedValues(boolean encryptMarkedValues) {
        this.encryptMarkedValues = encryptMarkedValues;
    }

    /**
     * Whether a variable that is designated by name but stored in plaintext may be read; default
     * {@code false} (the read fails, which also catches a tampered row replaced by plaintext). Set it
     * to {@code true} while existing plaintext data is migrated.
     */
    public void setAllowPlaintextRead(boolean allowPlaintextRead) {
        this.allowPlaintextRead = allowPlaintextRead;
    }

    /**
     * Validates the configuration and opens the key source; called by {@code preInit} and usable for
     * fail-fast startup checks (the Spring Boot starter calls it when the bean is created).
     *
     * @return the key provider that is going to be used
     * @throws VariableEncryptionException if the configuration is invalid or the keys cannot be loaded
     */
    public KeyProvider validate() {
        return build().keyProvider;
    }

    private Built build() {
        KeyProvider provider = resolveKeyProvider();
        VariableNamePolicy policy = new VariableNamePolicy(variableNames);
        if (policy.patterns().isEmpty() && !encryptMarkedValues) {
            throw new VariableEncryptionException(
                    "Nothing would be encrypted: no variable names are configured and encryptMarkedValues is off");
        }
        return new Built(
                provider,
                new VariableEncryptor(new EnvelopeCipher(provider), policy, encryptMarkedValues, allowPlaintextRead));
    }

    private KeyProvider resolveKeyProvider() {
        boolean hasStatic = !keys.isEmpty();
        boolean hasKeyStore = keyStore != null && !keyStore.isBlank();
        int sources = (keyProvider != null ? 1 : 0) + (hasStatic ? 1 : 0) + (hasKeyStore ? 1 : 0);
        if (sources == 0) {
            throw new VariableEncryptionException("No key source configured: set keyProvider, keys with activeKeyId,"
                    + " or keyStore with keyStorePassword and activeKeyId");
        }
        if (sources > 1) {
            throw new VariableEncryptionException(
                    "More than one key source configured (keyProvider, keys, keyStore): use exactly one");
        }
        if (keyProvider != null) {
            return keyProvider;
        }
        if (hasStatic) {
            return new StaticKeyProvider(activeKeyId, keys);
        }
        if (keyStorePassword == null) {
            throw new VariableEncryptionException("keyStorePassword is required with keyStore");
        }
        return new KeyStoreKeyProvider(
                Path.of(keyStore),
                keyStoreType,
                resolvePassword(keyStorePassword).toCharArray(),
                activeKeyId);
    }

    private static String resolvePassword(String configured) {
        if (configured.startsWith("env:")) {
            String variable = configured.substring("env:".length()).strip();
            String value = System.getenv(variable);
            if (value == null) {
                throw new VariableEncryptionException(
                        "keyStorePassword refers to the environment variable '" + variable + "', which is not set");
            }
            return value;
        }
        return configured;
    }

    /**
     * Builds the encryptor, appends an internal installer plugin to the engine's top-level plugin list and puts a
     * guard in front of every command. The installer's {@code postInit} runs after the {@code postInit} of every other
     * plugin, also when this plugin sits inside a composite plugin (Spring Boot registers its plugin beans that way)
     * whose own list cannot be changed while it runs. The engine iterates the old list while this runs;
     * {@code postInit} iterates the new one. The guard fails any command (a job at engine start included) once the
     * registry or the fallback factory is replaced after the installer.
     */
    @Override
    public void preInit(ProcessEngineConfigurationImpl processEngineConfiguration) {
        Built built = build();
        this.encryptor = built.encryptor;
        List<ProcessEnginePlugin> plugins = new ArrayList<>(processEngineConfiguration.getProcessEnginePlugins());
        plugins.removeIf(plugin -> plugin instanceof Installer installer && installer.owner == this);
        plugins.add(new Installer(this, built.encryptor));
        processEngineConfiguration.setProcessEnginePlugins(plugins);
        processEngineConfiguration.setCustomPreCommandInterceptorsTxRequired(withGuard(
                processEngineConfiguration.getCustomPreCommandInterceptorsTxRequired(),
                built.encryptor,
                processEngineConfiguration));
        processEngineConfiguration.setCustomPreCommandInterceptorsTxRequiresNew(withGuard(
                processEngineConfiguration.getCustomPreCommandInterceptorsTxRequiresNew(),
                built.encryptor,
                processEngineConfiguration));
    }

    private List<CommandInterceptor> withGuard(
            List<CommandInterceptor> existing, VariableEncryptor current, ProcessEngineConfigurationImpl cfg) {
        List<CommandInterceptor> updated = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
        updated.add(0, new InstallationGuardInterceptor(current, cfg));
        return updated;
    }

    /**
     * Verifies that the encryption is in place after all plugins ran. The job executor may have started already (the
     * {@code ProcessEngineImpl} constructor starts it before this runs), but the guard interceptor made every command
     * fail while the check was open, so no variable was stored unencrypted. On a failed check the engine is closed
     * (the job executor stops, the engine is unregistered) before the exception is thrown.
     */
    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        VariableEncryptor current = encryptor();
        try {
            current.verifyInstalled((ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration());
        } catch (VariableEncryptionException e) {
            current.disarm();
            try {
                processEngine.close();
            } catch (RuntimeException closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }

    /**
     * Installs the encryption in {@code postInit}: the engine's {@code init()} ends with it, and only afterwards does
     * the {@code ProcessEngineImpl} constructor register the engine with the job executor, which starts executing
     * jobs ({@code postProcessEngineBuild} runs after that, too late to cover a job that runs at once). The
     * installer is the last top-level plugin, so it sees what the other plugins set in their {@code postInit}.
     */
    private static final class Installer extends AbstractProcessEnginePlugin {
        private final VariableEncryptionPlugin owner;
        private final VariableEncryptor encryptor;

        Installer(VariableEncryptionPlugin owner, VariableEncryptor encryptor) {
            this.owner = owner;
            this.encryptor = encryptor;
        }

        @Override
        public void postInit(ProcessEngineConfigurationImpl processEngineConfiguration) {
            encryptor.install(processEngineConfiguration);
        }
    }

    private VariableEncryptor encryptor() {
        VariableEncryptor current = encryptor;
        if (current == null) {
            throw new VariableEncryptionException("The plugin was not initialized: preInit did not run");
        }
        return current;
    }

    private record Built(KeyProvider keyProvider, VariableEncryptor encryptor) {}
}
