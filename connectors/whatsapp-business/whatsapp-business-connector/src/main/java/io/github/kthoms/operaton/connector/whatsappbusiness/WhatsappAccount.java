/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import io.github.kthoms.operaton.connector.whatsappbusiness.internal.DefaultIdempotencyKey;
import io.github.kthoms.operaton.connector.whatsappbusiness.internal.Json;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The WhatsApp Business account of one process engine: its validated configuration, the {@link WhatsappClient} and the
 * memory of sends that makes a repeated execution of the same step send nothing twice.
 *
 * <p>Thread-safe: the configuration is a snapshot that is never changed, the client is, and the memory of sends is
 * guarded by its own lock. The memory lives in this instance only (not shared between engines or JVMs, lost on
 * restart): it covers the job retry of a step whose transaction failed after WhatsApp accepted the message.
 */
public final class WhatsappAccount {

    private static final Logger LOG = LoggerFactory.getLogger(WhatsappAccount.class);

    private static final int REMEMBERED_SENDS = 10_000;

    private final WhatsappBusinessConfig config;
    private final WhatsappClient client;
    private final Map<String, Remembered> sent = new LinkedHashMap<>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Remembered> eldest) {
            return size() > REMEMBERED_SENDS;
        }
    };

    private final DefaultIdempotencyKey idempotencyKeys = new DefaultIdempotencyKey();

    private final Map<String, KeyLock> locks = new ConcurrentHashMap<>();

    private record Remembered(String payloadDigest, SendResult result) {}

    /**
     * @param config the settings; validated and copied
     * @throws WhatsappBusinessException for an invalid configuration
     */
    public WhatsappAccount(WhatsappBusinessConfig config) {
        this(new WhatsappClient(config));
    }

    WhatsappAccount(WhatsappClient client) {
        this.client = client;
        this.config = client.config();
    }

    /** The deriver of the default idempotency keys; its counters belong to this account, never to the JVM. */
    public DefaultIdempotencyKey idempotencyKeys() {
        return idempotencyKeys;
    }

    /** A copy of the validated configuration. */
    public WhatsappBusinessConfig config() {
        return config.copy();
    }

    /** The longest text stored in a string variable. */
    public int stringVariableLimit() {
        return config.getStringVariableLimit();
    }

    /**
     * Sends a validated call. A call whose idempotency key was already sent by this account returns the earlier
     * confirmation and sends nothing; a key reused with a different message fails.
     *
     * @throws WhatsappApiException when the Graph API answers with an error
     * @throws WhatsappBusinessException when the call cannot be made, or the key was used for a different message
     */
    public SendResult send(WhatsappCall call) {
        String key = call.idempotencyKey();
        if (key == null) {
            return client.send(call.payload());
        }
        String digest = digest(Json.write(call.payload()));
        // one lock per key: two executions of one step must not both send, but unrelated sends must not wait for each
        // other. The entry is counted and removed only by the last thread that uses it, so every thread that waits for
        // a key waits for the same lock object, also after a failed send.
        KeyLock lock = acquire(key);
        try {
            synchronized (lock) {
                Remembered earlier;
                synchronized (sent) {
                    earlier = sent.get(key);
                }
                if (earlier != null) {
                    if (!earlier.payloadDigest().equals(digest)) {
                        throw new WhatsappBusinessException("The idempotencyKey with the SHA-256 prefix " + keyRef(key)
                                + " was already used for a different message");
                    }
                    LOG.info(
                            "WhatsApp Business: the {} for the idempotencyKey with the SHA-256 prefix {} was already sent;"
                                    + " nothing is sent again",
                            call.description(),
                            keyRef(key));
                    return earlier.result();
                }
                SendResult result = client.send(call.payload());
                synchronized (sent) {
                    sent.put(key, new Remembered(digest, result));
                }
                return result;
            }
        } finally {
            release(key);
        }
    }

    /** The lock of a key; counts the users so that the entry lives as long as one of them needs it. */
    private KeyLock acquire(String key) {
        return locks.compute(key, (k, existing) -> {
            KeyLock lock = existing != null ? existing : new KeyLock();
            lock.users++;
            return lock;
        });
    }

    private void release(String key) {
        locks.compute(key, (k, existing) -> {
            if (existing == null) {
                throw new IllegalStateException("The lock of idempotencyKey '" + key + "' was released twice");
            }
            return --existing.users == 0 ? null : existing;
        });
    }

    /** A lock that counts its users; {@code users} is only changed inside {@link ConcurrentHashMap#compute}. */
    private static final class KeyLock {
        private int users;
    }

    /** How many keys have a lock right now: zero when no send is running. For tests. */
    int lockedKeys() {
        return locks.size();
    }

    /** A short SHA-256 prefix of a key that the caller chose (it may hold personal data): safe to log and to quote. */
    private static String keyRef(String key) {
        return digest(key).substring(0, 8);
    }

    private static String digest(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }

    /**
     * The account of the engine that executes the current command.
     *
     * @throws WhatsappBusinessException outside a command, or when {@link WhatsappBusinessPlugin} is not registered
     */
    public static WhatsappAccount current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new WhatsappBusinessException(
                    "No WhatsApp Business account: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new WhatsappBusinessException(
                    "No WhatsApp Business account: the connector must run inside a process engine command");
        }
        WhatsappBusinessPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getAccount();
        }
        throw new WhatsappBusinessException("WhatsappBusinessPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    static WhatsappBusinessPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof WhatsappBusinessPlugin whatsapp) {
                return whatsapp;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                WhatsappBusinessPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
