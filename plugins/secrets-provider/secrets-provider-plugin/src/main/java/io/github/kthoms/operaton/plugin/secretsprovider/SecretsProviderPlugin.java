/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider;

import io.github.kthoms.operaton.plugin.secretsprovider.internal.DirectorySecretProvider;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.EnvironmentSecretProvider;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.LeakGuard;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretCache;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretInputParameters;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretName;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretPlacementRule;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretProvider;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretRedactingInterceptor;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretResolver;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.SecretsSessionFactory;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.VaultConfig;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.VaultSecretProvider;
import io.github.kthoms.operaton.plugin.secretsprovider.internal.VaultTokenFile;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.operaton.bpm.engine.impl.interceptor.SessionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that makes secrets available to BPMN activities through input parameters written as
 * {@code ${secret('crm/api-token')}}
 * and keeps their values out of the variable store, the history and the logs.
 *
 * <p>It registers the expression function {@code secret(name)} ({@link SecretFunctions}) with the engine's expression
 * manager, resolves names from the configured providers in order ({@code environment}, {@code directory},
 * {@code vault}; HashiCorp Vault KV version 2 with token or Kubernetes auth), caches found values for
 * {@link #setCacheTtl(Duration) cacheTtl}, makes input parameters that call {@code secret(...)} transient, and wraps
 * the engine's variable serializers so that a variable that would be stored with a secret value fails the command
 * with a {@link SecretLeakException}. See the README for what this covers and what it cannot detect.
 *
 * <p>Register it as a {@code processEnginePlugin}; configure it before the engine is built. Invalid configuration
 * fails engine startup with a {@link SecretsProviderException} naming the setting. One plugin instance serves one
 * engine. Thread-safety: configure before the engine is built; afterwards the instance is safe for concurrent use.
 * It has no close method: on Java 17 the JDK HTTP client of the Vault provider cannot be closed, and its selector
 * thread lives until the plugin is garbage collected (after an engine is closed and, in a shared engine, after a
 * redeployment drops the plugin's class loader).
 */
public class SecretsProviderPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(SecretsProviderPlugin.class);

    /** The provider ids accepted by {@link #setProviders(Collection)}. */
    public static final Set<String> PROVIDER_IDS = Set.of("environment", "directory", "vault");

    /** The longest accepted cache TTL. */
    public static final Duration MAX_CACHE_TTL = Duration.ofDays(1);

    /** The shortest accepted Vault request timeout. */
    public static final Duration MIN_REQUEST_TIMEOUT = Duration.ofMillis(100);

    /** The longest accepted Vault request timeout. */
    public static final Duration MAX_REQUEST_TIMEOUT = Duration.ofMinutes(5);

    private static final Pattern MOUNT = Pattern.compile("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)*");

    private List<String> providers = List.of("environment");
    private Duration cacheTtl = Duration.ofMinutes(5);
    private String environmentPrefix = "OPERATON_SECRET_";
    private String directoryPath;
    private String vaultAddress;
    private String vaultKvMount = "secret";
    private String vaultAuthMethod = "token";
    private String vaultToken;
    private String vaultKubernetesRole;
    private String vaultKubernetesAuthMount = "kubernetes";
    private String vaultKubernetesJwtPath = "/var/run/secrets/kubernetes.io/serviceaccount/token";
    private Duration vaultRequestTimeout = Duration.ofSeconds(10);
    private boolean vaultAllowInsecureHttp = false;

    private UnaryOperator<String> environment = System::getenv;
    private volatile SecretResolver resolver;
    private volatile boolean initialized;
    private volatile LeakGuard leakGuard;
    private volatile Set<String> checkedSerializers = Set.of();

    /**
     * The providers to ask, in this order: {@code environment}, {@code directory}, {@code vault}. Default:
     * {@code environment}.
     */
    public void setProviders(Collection<String> providers) {
        this.providers = providers == null ? List.of() : new ArrayList<>(providers);
    }

    /** {@link #setProviders} for {@code bpm-platform.xml}: comma separated ({@code environment, vault}). */
    public void setProvidersText(String providers) {
        List<String> ids = new ArrayList<>();
        if (providers != null) {
            for (String id : providers.split(",", -1)) {
                ids.add(id.strip());
            }
        }
        setProviders(ids);
    }

    /** How long a resolved secret is cached; zero disables the cache. Default 5 minutes, at most 1 day. */
    public void setCacheTtl(Duration cacheTtl) {
        this.cacheTtl = cacheTtl;
    }

    /** {@link #setCacheTtl} in seconds, for {@code bpm-platform.xml}. */
    public void setCacheTtlSeconds(long seconds) {
        setCacheTtl(Duration.ofSeconds(seconds));
    }

    /**
     * Prefix of the environment variables of the {@code environment} provider; must not be blank. Default
     * {@code OPERATON_SECRET_}.
     */
    public void setEnvironmentPrefix(String environmentPrefix) {
        this.environmentPrefix = environmentPrefix;
    }

    /** The secrets directory of the {@code directory} provider; required when it is listed. */
    public void setDirectoryPath(String directoryPath) {
        this.directoryPath = directoryPath;
    }

    /** The Vault address, for example {@code https://vault.example.org:8200}; required for {@code vault}. */
    public void setVaultAddress(String vaultAddress) {
        this.vaultAddress = vaultAddress;
    }

    /** Mount path of the KV version 2 secrets engine; default {@code secret}. */
    public void setVaultKvMount(String vaultKvMount) {
        this.vaultKvMount = vaultKvMount;
    }

    /** {@code token} (default) or {@code kubernetes}. */
    public void setVaultAuthMethod(String vaultAuthMethod) {
        this.vaultAuthMethod = vaultAuthMethod;
    }

    /**
     * The Vault token for {@code token} auth: {@code env:NAME} reads it from the environment variable {@code NAME},
     * {@code file:PATH} from a file (a Vault Agent sink, say: the file is read at the first use and again whenever
     * Vault answers 403, so a rotated token is picked up); any other text is the token itself.
     */
    public void setVaultToken(String vaultToken) {
        this.vaultToken = vaultToken;
    }

    /** The Vault role for {@code kubernetes} auth; required with it. */
    public void setVaultKubernetesRole(String vaultKubernetesRole) {
        this.vaultKubernetesRole = vaultKubernetesRole;
    }

    /** Mount path of the Kubernetes auth method; default {@code kubernetes}. */
    public void setVaultKubernetesAuthMount(String vaultKubernetesAuthMount) {
        this.vaultKubernetesAuthMount = vaultKubernetesAuthMount;
    }

    /** The service account token file; default {@code /var/run/secrets/kubernetes.io/serviceaccount/token}. */
    public void setVaultKubernetesJwtPath(String vaultKubernetesJwtPath) {
        this.vaultKubernetesJwtPath = vaultKubernetesJwtPath;
    }

    /** Deadline of one Vault request, answer included; default 10 seconds, from 100 ms to 5 minutes. */
    public void setVaultRequestTimeout(Duration vaultRequestTimeout) {
        this.vaultRequestTimeout = vaultRequestTimeout;
    }

    /** {@link #setVaultRequestTimeout} in milliseconds, for {@code bpm-platform.xml}. */
    public void setVaultRequestTimeoutMillis(long millis) {
        setVaultRequestTimeout(Duration.ofMillis(millis));
    }

    /**
     * Allows plain {@code http://} to a Vault that is not on the loopback interface (tokens and secrets then travel
     * unencrypted). Default {@code false}: such an address stops startup.
     */
    public void setVaultAllowInsecureHttp(boolean vaultAllowInsecureHttp) {
        this.vaultAllowInsecureHttp = vaultAllowInsecureHttp;
    }

    /** The environment lookup; tests replace it. */
    void setEnvironment(UnaryOperator<String> environment) {
        this.environment = environment;
    }

    /**
     * Validates the configuration and builds the providers, without contacting Vault (it is contacted on the first
     * {@code secret(...)} that reaches it). Called by {@code preInit}; the Spring Boot starter calls it when the bean
     * is created, so that invalid configuration stops the application.
     *
     * @return the provider ids in lookup order
     * @throws SecretsProviderException naming the setting when the configuration is invalid
     */
    public List<String> validate() {
        return buildResolver().providerIds();
    }

    /**
     * Drops one secret from the cache, so that the next {@code secret(name)} reads it from its provider again (after
     * a rotation, say).
     *
     * @param name the secret name
     * @return whether it was cached
     * @throws SecretsProviderException when the engine has not been built with this plugin yet
     */
    public boolean invalidate(String name) {
        return started().cache().invalidate(SecretName.parse(name).value());
    }

    /**
     * Drops every secret from the cache.
     *
     * @throws SecretsProviderException when the engine has not been built with this plugin yet
     */
    public void invalidateAll() {
        started().cache().invalidateAll();
    }

    private SecretResolver started() {
        SecretResolver current = resolver;
        if (current == null) {
            throw new SecretsProviderException(
                    "The secrets provider plugin is not initialized: build the engine first");
        }
        return current;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        if (initialized) {
            throw new SecretsProviderException(
                    "This SecretsProviderPlugin instance is already registered with an engine: use one per engine");
        }
        List<SessionFactory> sessionFactories = configuration.getCustomSessionFactories() == null
                ? new ArrayList<>()
                : new ArrayList<>(configuration.getCustomSessionFactories());
        if (sessionFactories.stream().anyMatch(SecretsSessionFactory.class::isInstance)) {
            throw new SecretsProviderException("A SecretsProviderPlugin is registered twice with the engine");
        }
        SecretResolver built = buildResolver();
        sessionFactories.add(new SecretsSessionFactory(built));
        configuration.setCustomSessionFactories(sessionFactories);

        List<BpmnParseListener> parseListeners = configuration.getCustomPostBPMNParseListeners() == null
                ? new ArrayList<>()
                : new ArrayList<>(configuration.getCustomPostBPMNParseListeners());
        parseListeners.add(new SecretPlacementRule());
        parseListeners.add(new SecretInputParameters());
        configuration.setCustomPostBPMNParseListeners(parseListeners);

        // one instance per chain: an interceptor holds its successor
        configuration.setCustomPostCommandInterceptorsTxRequired(
                append(configuration.getCustomPostCommandInterceptorsTxRequired(), new SecretRedactingInterceptor()));
        configuration.setCustomPostCommandInterceptorsTxRequiresNew(append(
                configuration.getCustomPostCommandInterceptorsTxRequiresNew(), new SecretRedactingInterceptor()));

        this.resolver = built;
        this.initialized = true;
        LOG.info("Secrets provider active: providers {}, cache TTL {}", built.providerIds(), cacheTtl);
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        Method function;
        try {
            function = SecretFunctions.class.getMethod(SecretFunctions.FUNCTION_NAME, String.class);
        } catch (NoSuchMethodException e) {
            throw new SecretsProviderException("The function SecretFunctions.secret(String) is missing", e);
        }
        configuration.getExpressionManager().addFunction(SecretFunctions.FUNCTION_NAME, function);
        // before the engine object exists, so before its job executor can run a job (ProcessEngineImpl registers
        // the engine with the job executor in its constructor, which buildProcessEngine calls after init())
        started();
        LeakGuard guard = new LeakGuard();
        this.leakGuard = guard;
        this.checkedSerializers = guard.install(configuration);
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        LeakGuard guard = leakGuard;
        if (guard == null) {
            throw new SecretsProviderException("The secrets provider plugin was not initialized: postInit did not run");
        }
        guard.installLate(
                (ProcessEngineConfigurationImpl) processEngine.getProcessEngineConfiguration(), checkedSerializers);
    }

    private static List<CommandInterceptor> append(List<CommandInterceptor> interceptors, CommandInterceptor added) {
        List<CommandInterceptor> all = interceptors == null ? new ArrayList<>() : new ArrayList<>(interceptors);
        all.add(added);
        return all;
    }

    private SecretResolver buildResolver() {
        if (providers.isEmpty()) {
            throw new SecretsProviderException("providers is empty: list at least one of " + sorted(PROVIDER_IDS));
        }
        if (cacheTtl == null || cacheTtl.isNegative() || cacheTtl.compareTo(MAX_CACHE_TTL) > 0) {
            throw new SecretsProviderException(
                    "cacheTtl must be from 0 (no cache) to " + MAX_CACHE_TTL + ", was " + cacheTtl);
        }
        Set<String> seen = new LinkedHashSet<>();
        List<SecretProvider> built = new ArrayList<>();
        for (String raw : providers) {
            String id = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
            if (!PROVIDER_IDS.contains(id)) {
                throw new SecretsProviderException(
                        "providers: unknown provider '" + raw + "', expected one of " + sorted(PROVIDER_IDS));
            }
            if (!seen.add(id)) {
                throw new SecretsProviderException("providers: '" + id + "' is listed twice");
            }
            built.add(
                    switch (id) {
                        case "environment" -> new EnvironmentSecretProvider(environmentPrefix, environment);
                        case "directory" -> directoryProvider();
                        default -> new VaultSecretProvider(vaultConfig());
                    });
        }
        return new SecretResolver(built, new SecretCache(cacheTtl, System::nanoTime));
    }

    private SecretProvider directoryProvider() {
        if (directoryPath == null || directoryPath.isBlank()) {
            throw new SecretsProviderException("directoryPath is required when the provider 'directory' is listed");
        }
        return new DirectorySecretProvider(Path.of(directoryPath));
    }

    private VaultConfig vaultConfig() {
        URI address = vaultAddress();
        String kvMount = mount("vaultKvMount", vaultKvMount);
        if (vaultRequestTimeout == null
                || vaultRequestTimeout.compareTo(MIN_REQUEST_TIMEOUT) < 0
                || vaultRequestTimeout.compareTo(MAX_REQUEST_TIMEOUT) > 0) {
            throw new SecretsProviderException("vaultRequestTimeout must be from " + MIN_REQUEST_TIMEOUT + " to "
                    + MAX_REQUEST_TIMEOUT + ", was " + vaultRequestTimeout);
        }
        String method = vaultAuthMethod == null ? "" : vaultAuthMethod.strip().toLowerCase(Locale.ROOT);
        return switch (method) {
            case "token" -> {
                if (vaultKubernetesRole != null && !vaultKubernetesRole.isBlank()) {
                    throw new SecretsProviderException(
                            "vaultKubernetesRole is set but vaultAuthMethod is 'token': set vaultAuthMethod to"
                                    + " 'kubernetes' or remove the role");
                }
                yield new VaultConfig(
                        address,
                        kvMount,
                        VaultConfig.AuthMethod.TOKEN,
                        resolveToken(),
                        tokenFile(),
                        null,
                        null,
                        null,
                        vaultRequestTimeout);
            }
            case "kubernetes" -> {
                if (vaultKubernetesRole == null || vaultKubernetesRole.isBlank()) {
                    throw new SecretsProviderException(
                            "vaultKubernetesRole is required when vaultAuthMethod is 'kubernetes'");
                }
                if (vaultToken != null && !vaultToken.isBlank()) {
                    throw new SecretsProviderException(
                            "vaultToken is set but vaultAuthMethod is 'kubernetes': remove one of them");
                }
                if (vaultKubernetesJwtPath == null || vaultKubernetesJwtPath.isBlank()) {
                    throw new SecretsProviderException("vaultKubernetesJwtPath must not be blank");
                }
                yield new VaultConfig(
                        address,
                        kvMount,
                        VaultConfig.AuthMethod.KUBERNETES,
                        null,
                        null,
                        vaultKubernetesRole.strip(),
                        mount("vaultKubernetesAuthMount", vaultKubernetesAuthMount),
                        Path.of(vaultKubernetesJwtPath),
                        vaultRequestTimeout);
            }
            default ->
                throw new SecretsProviderException(
                        "vaultAuthMethod must be 'token' or 'kubernetes', was '" + vaultAuthMethod + "'");
        };
    }

    private URI vaultAddress() {
        if (vaultAddress == null || vaultAddress.isBlank()) {
            throw new SecretsProviderException("vaultAddress is required when the provider 'vault' is listed");
        }
        URI uri;
        try {
            uri = new URI(vaultAddress.strip());
        } catch (URISyntaxException e) {
            throw new SecretsProviderException("vaultAddress is not a valid URI (" + e.getReason() + ")");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http") || uri.getHost() == null) {
            throw new SecretsProviderException("vaultAddress must be an http(s) URL with a host");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new SecretsProviderException(
                    "vaultAddress must not contain user info, a query or a fragment: put the token into vaultToken");
        }
        if (scheme.equals("http") && !isLoopback(uri.getHost())) {
            if (!vaultAllowInsecureHttp) {
                throw new SecretsProviderException("vaultAddress uses plain http to the host '" + uri.getHost()
                        + "', which is not loopback: use https, or set"
                        + " vaultAllowInsecureHttp to accept that tokens and secrets travel unencrypted");
            }
            LOG.warn("Vault is used over plain http at host {}: tokens and secrets travel unencrypted", uri.getHost());
        }
        String text = uri.toString();
        return URI.create(text.endsWith("/") ? text : text + "/");
    }

    private static boolean isLoopback(String host) {
        if (host.equalsIgnoreCase("localhost")) {
            return true;
        }
        try {
            return InetAddress.getByName(host).isLoopbackAddress();
        } catch (UnknownHostException e) {
            LOG.debug("Vault host {} does not resolve; treated as not loopback", host);
            return false;
        }
    }

    private static String mount(String setting, String value) {
        String mount = value == null ? "" : value.strip();
        while (mount.startsWith("/")) {
            mount = mount.substring(1);
        }
        while (mount.endsWith("/")) {
            mount = mount.substring(0, mount.length() - 1);
        }
        if (!MOUNT.matcher(mount).matches()
                || List.of(mount.split("/")).stream().anyMatch(s -> s.equals(".") || s.equals(".."))) {
            throw new SecretsProviderException(
                    setting + " '" + value + "' must be a path of A-Z a-z 0-9 _ . - segments, for example 'secret'");
        }
        return mount;
    }

    /** The literal or environment token, or {@code null} for {@code file:}, which the authenticator reads itself. */
    private String resolveToken() {
        if (vaultToken == null || vaultToken.isBlank()) {
            throw new SecretsProviderException(
                    "vaultToken is required when vaultAuthMethod is 'token'" + " (the token, env:NAME or file:PATH)");
        }
        if (vaultToken.startsWith("file:")) {
            return null;
        }
        if (vaultToken.startsWith("env:")) {
            String variable = vaultToken.substring("env:".length()).strip();
            String token = environment.apply(variable);
            if (token == null || token.isBlank()) {
                throw new SecretsProviderException(
                        "vaultToken refers to the environment variable '" + variable + "', which is not set or empty");
            }
            return token.strip();
        }
        return vaultToken.strip();
    }

    /** The token file of {@code file:PATH}, checked to be readable now; {@code null} for other token forms. */
    private Path tokenFile() {
        if (vaultToken == null || !vaultToken.startsWith("file:")) {
            return null;
        }
        Path file = Path.of(vaultToken.substring("file:".length()).strip());
        VaultTokenFile.read(file); // fails at startup when missing, empty or too large
        return file;
    }

    private static List<String> sorted(Set<String> ids) {
        return ids.stream().sorted().toList();
    }
}
