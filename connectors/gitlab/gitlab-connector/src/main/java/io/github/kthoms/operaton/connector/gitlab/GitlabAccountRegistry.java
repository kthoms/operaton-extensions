/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import io.github.kthoms.operaton.connector.gitlab.internal.LongText;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named GitLab accounts of one process engine. Validated when constructed (a configuration
 * error stops the engine at startup); no network access happens before
 * the first call.
 *
 * <p>Thread-safe: every account's configuration is copied into a snapshot when the registry is built, so
 * later changes of the caller's objects (a setter call, a property rebind) have no effect.
 */
public final class GitlabAccountRegistry implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GitlabAccountRegistry.class);

    /** Default {@code string-variable-limit}: 2000 characters, the width of the text column on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = LongText.DEFAULT_STRING_VARIABLE_LIMIT;

    private final Map<String, GitlabClient> clients = new LinkedHashMap<>();
    private final String defaultAccount;
    private final int stringVariableLimit;
    private final ScheduledExecutorService watchdog;

    /**
     * @param configs the accounts by name; at least one
     * @param defaultAccount the account used when a call names none; may be {@code null} when there is
     *     exactly one account
     */
    public GitlabAccountRegistry(Map<String, GitlabAccountConfig> configs, String defaultAccount) {
        this(configs, defaultAccount, DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param configs the accounts by name; at least one
     * @param defaultAccount the account used when a call names none; may be {@code null} when there is
     *     exactly one account
     * @param stringVariableLimit the longest text a delegate stores as a string variable, 1 to 4000: 2000 is
     *     the width of the engine's text column on Oracle, 4000 on the other databases; longer text is stored
     *     as a JSON object value
     * @throws GitlabException for an empty or invalid configuration or a limit outside 1 to 4000
     */
    public GitlabAccountRegistry(
            Map<String, GitlabAccountConfig> configs, String defaultAccount, int stringVariableLimit) {
        this(configs, defaultAccount, stringVariableLimit, Sleeper.real(), Clock.systemUTC());
    }

    GitlabAccountRegistry(
            Map<String, GitlabAccountConfig> configs, String defaultAccount, Sleeper sleeper, Clock clock) {
        this(configs, defaultAccount, DEFAULT_STRING_VARIABLE_LIMIT, sleeper, clock);
    }

    GitlabAccountRegistry(
            Map<String, GitlabAccountConfig> configs,
            String defaultAccount,
            int stringVariableLimit,
            Sleeper sleeper,
            Clock clock) {
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
        this.watchdog = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "gitlab-connector-response-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        try {
            if (configs == null || configs.isEmpty()) {
                throw new GitlabException("No GitLab account configured: define at least one account under "
                        + "operaton.extensions.connector.gitlab.accounts");
            }
            configs.forEach((name, config) -> {
                if (name == null || name.isBlank()) {
                    throw new GitlabException("A GitLab account needs a non-blank name");
                }
                if (config == null) {
                    throw new GitlabException("GitLab account '" + name + "' has no configuration");
                }
                GitlabAccountConfig snapshot = config.copy();
                snapshot.validate(name);
                if (snapshot.usesInsecureHttp()) {
                    LOG.warn(
                            "GitLab account '{}': allow-insecure-http is set and base-url uses plain http to a host that is"
                                    + " not loopback: every call sends the access token unencrypted",
                            name);
                }
                clients.put(name, new GitlabClient(name, snapshot, sleeper, clock, watchdog));
            });
            if (defaultAccount != null && !defaultAccount.isBlank() && !clients.containsKey(defaultAccount)) {
                throw new GitlabException("The default GitLab account '" + defaultAccount
                        + "' is not configured; configured: " + clients.keySet());
            }
            this.defaultAccount = defaultAccount == null || defaultAccount.isBlank() ? null : defaultAccount;
        } catch (RuntimeException e) {
            watchdog.shutdownNow();
            throw e;
        }
    }

    /**
     * Stops the thread that watches for stalled answers. Idempotent. Call it after the engine was closed (the
     * Spring Boot starter does it when the application context closes); a call after it fails with an explanation.
     */
    @Override
    public void close() {
        watchdog.shutdownNow();
    }

    /** Whether {@link #close()} was called. */
    boolean isClosed() {
        return watchdog.isShutdown();
    }

    /** The longest text a delegate stores as a string variable; longer text becomes a JSON object value. */
    public int stringVariableLimit() {
        return stringVariableLimit;
    }

    /** The accounts whose worst-case call time is longer than {@code lockTimeMillis}. */
    List<String> accountsExceeding(long lockTimeMillis) {
        List<String> names = new ArrayList<>();
        clients.forEach((name, client) -> {
            if (client.worstCaseCall().toMillis() > lockTimeMillis) {
                names.add(name);
            }
        });
        return names;
    }

    /** The accounts whose pipeline wait, at its maximum, can outlast {@code lockTimeMillis}. */
    List<String> accountsWaitingLongerThan(long lockTimeMillis) {
        List<String> names = new ArrayList<>();
        clients.forEach((name, client) -> {
            if (client.worstCaseWaitingCall().toMillis() > lockTimeMillis) {
                names.add(name);
            }
        });
        return names;
    }

    /**
     * The registry of the engine that executes the current command.
     *
     * @throws GitlabException when called outside a command or when {@link GitlabConnectorPlugin} is
     *     not registered with the engine
     */
    public static GitlabAccountRegistry current() {
        ProcessEngineConfigurationImpl configuration;
        try {
            configuration = Context.getProcessEngineConfiguration();
        } catch (IllegalStateException e) {
            throw new GitlabException("No GitLab registry: the connector must run inside a process engine command", e);
        }
        if (configuration == null) {
            throw new GitlabException("No GitLab registry: the connector must run inside a process engine command");
        }
        GitlabConnectorPlugin found = find(configuration.getProcessEnginePlugins());
        if (found != null) {
            return found.getRegistry();
        }
        throw new GitlabException("GitlabConnectorPlugin is not registered with process engine '"
                + configuration.getProcessEngineName() + "': add it to the engine's processEnginePlugins");
    }

    /** Finds the plugin, also inside the composite plugin that Spring Boot wraps plugins in. */
    private static GitlabConnectorPlugin find(List<ProcessEnginePlugin> plugins) {
        for (ProcessEnginePlugin plugin : plugins) {
            if (plugin instanceof GitlabConnectorPlugin gitlabPlugin) {
                return gitlabPlugin;
            }
            if (plugin instanceof CompositeProcessEnginePlugin composite) {
                GitlabConnectorPlugin nested = find(composite.getPlugins());
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * The client of the account with the given name, or of the default account when {@code name} is
     * {@code null} or blank.
     *
     * @throws GitlabException for an unknown name, or when no default can be determined
     */
    public GitlabClient account(String name) {
        String resolved = name;
        if (resolved == null || resolved.isBlank()) {
            resolved = defaultAccount;
            if (resolved == null && clients.size() == 1) {
                resolved = clients.keySet().iterator().next();
            }
            if (resolved == null) {
                throw new GitlabException("No 'account' given and no default account configured; configured accounts: "
                        + clients.keySet());
            }
        }
        GitlabClient client = clients.get(resolved);
        if (client == null) {
            throw new GitlabException(
                    "Unknown GitLab account in parameter 'account'; configured accounts: " + clients.keySet());
        }
        return client;
    }
}
