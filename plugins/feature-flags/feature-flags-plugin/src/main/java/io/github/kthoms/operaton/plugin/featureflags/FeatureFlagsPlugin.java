/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags;

import dev.openfeature.sdk.Client;
import dev.openfeature.sdk.FeatureProvider;
import dev.openfeature.sdk.NoOpProvider;
import dev.openfeature.sdk.OpenFeatureAPI;
import dev.openfeature.sdk.exceptions.OpenFeatureError;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers the expression function {@code flag(key, default)}, backed by an OpenFeature client, in an engine:
 * {@code ${flag('new-pricing', false)}} in a gateway condition, a listener or a task expression.
 *
 * <p>Data protection: the evaluation context leaves the engine (SaaS providers receive it); {@link
 * #setContextAttributes} limits the built-in attributes. See the README.
 *
 * <p>The type of the default selects the flag type (boolean, string, number, map or list), the evaluation context
 * comes from the current execution (business key as targeting key, process definition key and id, process instance
 * id, tenant id and the process variables named in {@link #setContextVariables}). A flag that cannot be evaluated
 * (unknown, wrong type, provider error, provider not yet initialized) yields the default and a WARN with the cause; this is the one deliberate
 * fallback of the plugin, it is what OpenFeature's contract and the use case "keep running when the flag service is
 * down" ask for. That fallback is for evaluation time only: a provider <em>handed to the plugin</em>
 * ({@link #setProvider}, {@link #setProviderClass}, the Spring Boot starter's bean) is awaited at engine start
 * ({@code setProviderAndWait}) and must initialize, or the engine refuses to start. A provider the application binds
 * itself ({@code OpenFeatureAPI.setProvider(domain, provider)} in its own code) is not awaited by the plugin: the
 * engine starts and evaluations fall back with a WARN ("provider not yet initialized") until it is ready (one that
 * fails to initialize stays in that state), which is the way to start the engine while the flag service is down.
 *
 * <p>The client belongs to a <em>domain</em> of the OpenFeature API (default {@value #DEFAULT_DOMAIN}); the plugin
 * never sets the global default provider. The provider comes from {@link #setProvider} or {@link #setProviderClass},
 * or the application has bound one to the domain through {@code OpenFeatureAPI.setProviderAndWait(domain, provider)}
 * before the engine starts. Without either, OpenFeature's own rule applies: a domain without a provider of its own
 * uses the global default provider, if the application has set one ({@code OpenFeatureAPI.setProviderAndWait(provider)}).
 * The engine refuses to start only when neither the domain nor the global default has a provider. One plugin instance
 * serves one engine; engines of one JVM that need different providers use different domains. The plugin does not
 * shut the provider down and does not unbind it when its engine closes: the application owns it
 * ({@code OpenFeatureAPI.getInstance().shutdown()}). A new engine that binds another provider instance to a domain
 * still bound by a closed engine therefore fails to start; it uses a domain of its own, or the application shuts the
 * OpenFeature API down first.
 */
public class FeatureFlagsPlugin extends AbstractProcessEnginePlugin {

    /** The OpenFeature domain used when none is configured. */
    public static final String DEFAULT_DOMAIN = "operaton";

    private static final Logger LOG = LoggerFactory.getLogger(FeatureFlagsPlugin.class);
    private static final String PREFIX = "feature-flags: ";

    private String domain = DEFAULT_DOMAIN;
    private FeatureProvider provider;
    private String providerClass;
    private List<String> contextVariables = List.of();
    private ContextAttributes contextAttributes = ContextAttributes.ALL;
    private volatile FlagEvaluator evaluator;

    /** Name of the OpenFeature domain of this engine's client; default {@value #DEFAULT_DOMAIN}. */
    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = domain;
    }

    public FeatureProvider getProvider() {
        return provider;
    }

    /** The provider to bind to the domain at engine start; leave unset when the application binds it itself. */
    public void setProvider(FeatureProvider provider) {
        this.provider = provider;
    }

    public String getProviderClass() {
        return providerClass;
    }

    /**
     * Class name of a {@link FeatureProvider} with a public no-argument constructor, for {@code bpm-platform.xml},
     * which can only pass text. Loaded through the thread's context class loader.
     */
    public void setProviderClass(String providerClass) {
        this.providerClass = providerClass;
    }

    public List<String> getContextVariables() {
        return contextVariables;
    }

    /** Names of process variables that become attributes of the evaluation context (unset variables are left out). */
    public void setContextVariables(List<String> contextVariables) {
        this.contextVariables = contextVariables == null ? List.of() : List.copyOf(contextVariables);
    }

    /** Same as {@link #setContextVariables(List)} from comma separated text, for {@code bpm-platform.xml}. */
    public void setContextVariablesText(String names) {
        List<String> parsed = new ArrayList<>();
        if (names != null && !names.isBlank()) {
            for (String name : names.split(",", -1)) {
                parsed.add(name.trim());
            }
        }
        setContextVariables(parsed);
    }

    public ContextAttributes getContextAttributes() {
        return contextAttributes;
    }

    /**
     * What of the built-in context attributes (targeting key, business key, process and tenant ids) goes to the flag
     * provider: {@link ContextAttributes#ALL} (default, clear text), {@link ContextAttributes#HASHED} or {@link
     * ContextAttributes#NONE}. The {@link #setContextVariables} are sent as they are in every mode.
     */
    public void setContextAttributes(ContextAttributes contextAttributes) {
        this.contextAttributes = Objects.requireNonNull(contextAttributes, "contextAttributes");
    }

    /** Same as {@link #setContextAttributes(ContextAttributes)} from text ({@code all}, {@code hashed}, {@code none}). */
    public void setContextAttributesText(String contextAttributes) {
        this.contextAttributes = ContextAttributes.parse(contextAttributes);
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        if (domain == null || domain.isBlank()) {
            throw new IllegalArgumentException(PREFIX + "domain must not be blank");
        }
        if (provider != null && providerClass != null && !providerClass.isBlank()) {
            throw new IllegalArgumentException(PREFIX + "set either provider or providerClass, not both");
        }
        for (String name : contextVariables) {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException(PREFIX + "contextVariables must not contain a blank name");
            }
            if (FlagEvaluator.RESERVED_ATTRIBUTES.contains(name)) {
                throw new IllegalArgumentException(PREFIX + "contextVariables must not contain '" + name
                        + "': the plugin sets that attribute itself (" + FlagEvaluator.RESERVED_ATTRIBUTES + ")");
            }
        }
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        if (evaluator != null) {
            throw new IllegalStateException(
                    PREFIX + "one plugin instance serves one engine; it is already applied to another engine");
        }
        EngineBinding.install(configuration);
        Client client = bindProvider();
        client.addHooks(new FlagLogHook());
        evaluator = new FlagEvaluator(client, contextVariables, contextAttributes);
        LOG.info(
                "feature-flags: flag() registered, OpenFeature domain '{}', context variables {}",
                domain,
                contextVariables);
    }

    /** The evaluator of the engine this plugin was applied to; {@code flag()} reads it through the plugin list. */
    FlagEvaluator evaluator() {
        FlagEvaluator current = evaluator;
        if (current == null) {
            throw new IllegalStateException(PREFIX + "the plugin has not been applied to an engine yet");
        }
        return current;
    }

    /** Check and bind of the provider; package-private for the concurrency test. */
    Client bindProvider() {
        OpenFeatureAPI api = OpenFeatureAPI.getInstance();
        FeatureProvider toBind = provider != null ? provider : instantiateProviderClass();
        // The check and the bind are one step: OpenFeatureAPI is the JVM singleton that owns the domain registry, so
        // its monitor is the lock that every engine of the JVM shares, without a static field of our own (static
        // state would outlive the classloader scope of this plugin and need resetting). Otherwise two engines could
        // both pass the check and the later bind would silently replace the earlier engine's provider.
        synchronized (api) {
            return bindProvider(api, toBind);
        }
    }

    private Client bindProvider(OpenFeatureAPI api, FeatureProvider toBind) {
        FeatureProvider inDomain = api.getProvider(domain);
        boolean domainHasOwnProvider = inDomain != api.getProvider();
        if (toBind != null) {
            if (domainHasOwnProvider && inDomain != toBind) {
                throw new IllegalStateException(PREFIX + "the OpenFeature domain '" + domain
                        + "' is already bound to another provider ("
                        + inDomain.getMetadata().getName()
                        + "); give each engine with its own provider its own domain. A provider stays bound after "
                        + "its engine closes: to bind a new provider to this domain, call "
                        + "OpenFeatureAPI.getInstance().shutdown() first (it shuts down and unbinds every provider "
                        + "of the JVM) or reuse the bound provider instance");
            }
            try {
                api.setProviderAndWait(domain, toBind);
            } catch (OpenFeatureError e) {
                throw new IllegalStateException(
                        PREFIX + "the OpenFeature provider for domain '" + domain + "' failed to initialize: "
                                + e.getMessage(),
                        e);
            }
        } else if (inDomain instanceof NoOpProvider) {
            throw new IllegalStateException(PREFIX + "no OpenFeature provider for domain '" + domain
                    + "' and no global default provider: set provider or providerClass, or bind one with "
                    + "OpenFeatureAPI.setProviderAndWait(\"" + domain + "\", provider) before the engine starts");
        }
        return api.getClient(domain);
    }

    private FeatureProvider instantiateProviderClass() {
        if (providerClass == null || providerClass.isBlank()) {
            return null;
        }
        try {
            ClassLoader loader = Thread.currentThread().getContextClassLoader();
            // Load without initializing, check the type, only then run the static initializer.
            Class<?> type = Class.forName(providerClass, false, loader);
            if (!FeatureProvider.class.isAssignableFrom(type)) {
                throw new IllegalArgumentException(
                        PREFIX + "providerClass " + providerClass + " is not a dev.openfeature.sdk.FeatureProvider");
            }
            Class.forName(providerClass, true, loader);
            return (FeatureProvider) type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalArgumentException(
                    PREFIX + "providerClass " + providerClass + " cannot be instantiated with a public no-argument "
                            + "constructor: " + e,
                    e);
        }
    }
}
