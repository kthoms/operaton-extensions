/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings.ClientAuth;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings.Tls;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.CloseOnEngineShutdownInterceptor;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.internal.GrpcRuntime;
import io.grpc.ServerServiceDefinition;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Serves the external tasks of the engine over gRPC: long polling fetch-and-lock, complete, unlock, handle
 * failure, handle BPMN error, extend lock and the content of binary variables, with typed variables. The
 * server starts when the engine has been built and stops when it is closed; see the extension's README for the
 * contract ({@code operaton_external_task.proto}) and the Java client in the {@code ...client} package.
 *
 * <pre>{@code
 * GrpcExternalTasksPlugin plugin = new GrpcExternalTasksPlugin();
 * plugin.setPort(9090);
 * plugin.setBearerTokens(Map.of("worker", "a-long-random-token-of-at-least-16-chars"));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p><b>Security.</b> Every call is authenticated as an engine user (a bearer token from
 * {@link #setBearerTokens}, the CN of a client certificate, or your own {@link GrpcAuthenticator}) and every
 * engine call of it runs as that user, so the engine's authorization and tenant checks apply. The plugin
 * therefore refuses to start when
 * <ul>
 *   <li>no authentication is configured, unless {@link #setAllowAnonymous(boolean)} (anonymous calls run
 *       without authorization checks: full access);
 *   <li>the engine has authorization disabled, unless {@link #setAllowWithoutAuthorization(boolean)};
 *   <li>it would listen in plaintext on a non-loopback address, unless
 *       {@link #setAllowInsecureTransport(boolean)}.
 * </ul>
 *
 * <p><b>Configuration styles.</b> The scalar properties (String, int, long, boolean) are plain setters and
 * can be set from XML configuration and {@code bpm-platform.xml}; the bearer tokens, the authenticators and the
 * allowed object types need Java or Spring configuration.
 *
 * <p>One plugin instance serves one engine. The plugin is {@link AutoCloseable}: a plain engine closes it
 * through an interceptor when the engine is closed, the Spring Boot starter also closes it on shutdown;
 * closing twice is harmless. Thread-safe after the engine has been built.
 */
public class GrpcExternalTasksPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GrpcExternalTasksPlugin.class);

    private String host = GrpcExternalTasksSettings.DEFAULT_HOST;
    private int port = GrpcExternalTasksSettings.DEFAULT_PORT;
    private String tlsKeyStore;
    private String tlsKeyStorePassword;
    private String tlsStoreType = "PKCS12";
    private String tlsTrustStore;
    private String tlsTrustStorePassword;
    private String tlsCaCertificate;
    private ClientAuth tlsClientAuth = ClientAuth.NONE;
    private Map<String, String> bearerTokens = Map.of();
    private boolean clientCertificateAuthentication;
    private boolean allowAnonymous;
    private boolean allowWithoutAuthorization;
    private boolean allowInsecureTransport;
    private int maxInboundMessageBytes = GrpcExternalTasksSettings.DEFAULT_MAX_INBOUND_MESSAGE_BYTES;
    private int maxTasksPerRequest = GrpcExternalTasksSettings.DEFAULT_MAX_TASKS_PER_REQUEST;
    private int maxPendingRequests = GrpcExternalTasksSettings.DEFAULT_MAX_PENDING_REQUESTS;
    private int maxPendingRequestsPerStream = GrpcExternalTasksSettings.DEFAULT_MAX_PENDING_REQUESTS_PER_STREAM;
    private long maxLockDurationMillis = GrpcExternalTasksSettings.DEFAULT_MAX_LOCK_DURATION_MILLIS;
    private int maxBinaryVariableBytes = GrpcExternalTasksSettings.DEFAULT_MAX_BINARY_VARIABLE_BYTES;
    private long pollIntervalMillis = GrpcExternalTasksSettings.DEFAULT_POLL_INTERVAL_MILLIS;
    private int workerThreads = GrpcExternalTasksSettings.DEFAULT_WORKER_THREADS;
    private long shutdownTimeoutMillis = GrpcExternalTasksSettings.DEFAULT_SHUTDOWN_TIMEOUT_MILLIS;
    private Set<String> allowedObjectTypes = Set.of();
    private List<GrpcAuthenticator> authenticators = List.of();
    private boolean autoStart = true;

    private GrpcRuntime runtime;
    private ProcessEngine engine;

    /** Address to bind; default {@value GrpcExternalTasksSettings#DEFAULT_HOST}. */
    public void setHost(String host) {
        this.host = host;
    }

    /** TCP port; default {@value GrpcExternalTasksSettings#DEFAULT_PORT}, 0 picks a free port. */
    public void setPort(int port) {
        this.port = port;
    }

    /** Key store file with the server certificate; setting it switches TLS on. */
    public void setTlsKeyStore(String tlsKeyStore) {
        this.tlsKeyStore = tlsKeyStore;
    }

    public void setTlsKeyStorePassword(String tlsKeyStorePassword) {
        this.tlsKeyStorePassword = tlsKeyStorePassword;
    }

    /** Type of the key store and trust store files; default PKCS12. */
    public void setTlsStoreType(String tlsStoreType) {
        this.tlsStoreType = tlsStoreType;
    }

    /** Trust store file with the CA certificates that sign client certificates (mutual TLS). */
    public void setTlsTrustStore(String tlsTrustStore) {
        this.tlsTrustStore = tlsTrustStore;
    }

    public void setTlsTrustStorePassword(String tlsTrustStorePassword) {
        this.tlsTrustStorePassword = tlsTrustStorePassword;
    }

    /** PEM file with the CA certificate(s) that sign client certificates; alternative to the trust store. */
    public void setTlsCaCertificate(String tlsCaCertificate) {
        this.tlsCaCertificate = tlsCaCertificate;
    }

    /** {@code none} (default), {@code optional} or {@code require}: whether clients present a certificate. */
    public void setTlsClientAuth(String tlsClientAuth) {
        this.tlsClientAuth = ClientAuth.parse(tlsClientAuth);
    }

    /** Bearer token by engine user id; every token has at least 16 characters and belongs to one user. */
    public void setBearerTokens(Map<String, String> bearerTokens) {
        this.bearerTokens = new LinkedHashMap<>(bearerTokens);
    }

    /** Authenticate callers as the user named by the CN of their client certificate. */
    public void setClientCertificateAuthentication(boolean clientCertificateAuthentication) {
        this.clientCertificateAuthentication = clientCertificateAuthentication;
    }

    /** Your own authenticators; they are asked first, in order. */
    public void setAuthenticators(List<GrpcAuthenticator> authenticators) {
        this.authenticators = List.copyOf(authenticators);
    }

    /** Accept calls without credentials. They run without authorization checks: full access. */
    public void setAllowAnonymous(boolean allowAnonymous) {
        this.allowAnonymous = allowAnonymous;
    }

    /** Start on an engine with authorization disabled: every authenticated user can then do everything. */
    public void setAllowWithoutAuthorization(boolean allowWithoutAuthorization) {
        this.allowWithoutAuthorization = allowWithoutAuthorization;
    }

    /** Accept plaintext on a non-loopback address (TLS ends in front of the server). */
    public void setAllowInsecureTransport(boolean allowInsecureTransport) {
        this.allowInsecureTransport = allowInsecureTransport;
    }

    /** Largest accepted message, bytes; default 4 MiB. */
    public void setMaxInboundMessageBytes(int maxInboundMessageBytes) {
        this.maxInboundMessageBytes = maxInboundMessageBytes;
    }

    /** Largest {@code max_tasks} of a fetch request; default 100. */
    public void setMaxTasksPerRequest(int maxTasksPerRequest) {
        this.maxTasksPerRequest = maxTasksPerRequest;
    }

    /** Fetch requests that may wait for tasks, all streams together; default 1000. */
    public void setMaxPendingRequests(int maxPendingRequests) {
        this.maxPendingRequests = maxPendingRequests;
    }

    /** Fetch requests that may wait for tasks on one stream; default 8. */
    public void setMaxPendingRequestsPerStream(int maxPendingRequestsPerStream) {
        this.maxPendingRequestsPerStream = maxPendingRequestsPerStream;
    }

    /** Largest lock duration of a topic or a lock extension, milliseconds; default one day. */
    public void setMaxLockDurationMillis(long maxLockDurationMillis) {
        this.maxLockDurationMillis = maxLockDurationMillis;
    }

    /** Largest content {@code GetBinaryVariable} returns, bytes; default 4 MiB. */
    public void setMaxBinaryVariableBytes(int maxBinaryVariableBytes) {
        this.maxBinaryVariableBytes = maxBinaryVariableBytes;
    }

    /** How often waiting requests look for tasks no signal announced, milliseconds (at least 100); default 5000. */
    public void setPollIntervalMillis(long pollIntervalMillis) {
        this.pollIntervalMillis = pollIntervalMillis;
    }

    /** Threads for engine calls, and as many for waiting fetch requests; default 8. */
    public void setWorkerThreads(int workerThreads) {
        this.workerThreads = workerThreads;
    }

    /** How long stopping waits for calls in progress, milliseconds; default 10000. */
    public void setShutdownTimeoutMillis(long shutdownTimeoutMillis) {
        this.shutdownTimeoutMillis = shutdownTimeoutMillis;
    }

    /** Class names an OBJECT variable may be set with; empty (default) rejects OBJECT input. */
    public void setAllowedObjectTypes(Set<String> allowedObjectTypes) {
        this.allowedObjectTypes = Set.copyOf(allowedObjectTypes);
    }

    /**
     * Whether the Netty server starts when the engine has been built (default). Set to {@code false} to add
     * {@link #serviceDefinition()} to a gRPC server of your own, or to {@link #start()} it yourself.
     */
    public void setAutoStart(boolean autoStart) {
        this.autoStart = autoStart;
    }

    /** The validated configuration. */
    public GrpcExternalTasksSettings settings() {
        return new GrpcExternalTasksSettings(
                host,
                port,
                new Tls(
                        tlsKeyStore,
                        tlsKeyStorePassword,
                        tlsStoreType,
                        tlsTrustStore,
                        tlsTrustStorePassword,
                        tlsCaCertificate,
                        tlsClientAuth),
                bearerTokens,
                clientCertificateAuthentication,
                allowAnonymous,
                allowWithoutAuthorization,
                allowInsecureTransport,
                maxInboundMessageBytes,
                maxTasksPerRequest,
                maxPendingRequests,
                maxPendingRequestsPerStream,
                maxLockDurationMillis,
                maxBinaryVariableBytes,
                pollIntervalMillis,
                workerThreads,
                shutdownTimeoutMillis,
                allowedObjectTypes);
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        GrpcExternalTasksSettings settings = settings(); // refuses an invalid configuration before the engine starts
        requireAuthentication(settings);
        requireAuthorization(configuration.isAuthorizationEnabled(), configuration.getProcessEngineName());
        List<CommandInterceptor> existing = configuration.getCustomPreCommandInterceptorsTxRequired();
        List<CommandInterceptor> withClose = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
        withClose.add(new CloseOnEngineShutdownInterceptor(this::close));
        configuration.setCustomPreCommandInterceptorsTxRequired(withClose);
    }

    private void requireAuthentication(GrpcExternalTasksSettings settings) {
        boolean any = !settings.bearerTokens().isEmpty()
                || settings.clientCertificateAuthentication()
                || !authenticators.isEmpty()
                || settings.allowAnonymous();
        if (!any) {
            throw new IllegalStateException("No way to authenticate gRPC callers is configured. Set bearerTokens,"
                    + " clientCertificateAuthentication (with mutual TLS) or authenticators; allowAnonymous=true"
                    + " accepts every caller with full access.");
        }
        if (settings.allowAnonymous()) {
            LOG.warn("allowAnonymous is set: gRPC callers without credentials run without authorization checks");
        }
    }

    private void requireAuthorization(boolean authorizationEnabled, String engineName) {
        if (authorizationEnabled) {
            return;
        }
        if (!allowWithoutAuthorization) {
            throw new IllegalStateException("Engine '" + engineName + "' has authorization disabled: every"
                    + " authenticated gRPC user could read and change every external task. Enable the engine's"
                    + " authorization (authorizationEnabled=true) or, if the callers are fully trusted, set"
                    + " allowWithoutAuthorization=true on the GrpcExternalTasksPlugin"
                    + " (operaton.extensions.plugin.grpc-external-tasks.allow-without-authorization=true).");
        }
        LOG.warn(
                "Engine '{}' has authorization disabled and allowWithoutAuthorization is set: every authenticated"
                        + " gRPC user can read and change every external task.",
                engineName);
    }

    @Override
    public synchronized void postProcessEngineBuild(ProcessEngine processEngine) {
        if (runtime != null) {
            throw new IllegalStateException("GrpcExternalTasksPlugin is registered with more than one engine");
        }
        requireAuthorization(
                processEngine.getProcessEngineConfiguration().isAuthorizationEnabled(), processEngine.getName());
        GrpcExternalTasksSettings settings = settings();
        List<GrpcAuthenticator> chain = new ArrayList<>(authenticators);
        if (!settings.bearerTokens().isEmpty()) {
            chain.add(new BearerTokenAuthenticator(
                    settings.bearerTokens(), userId -> AuthenticatedUser.forUser(processEngine, userId)));
        }
        if (settings.clientCertificateAuthentication()) {
            chain.add(new ClientCertificateAuthenticator(userId -> AuthenticatedUser.forUser(processEngine, userId)));
        }
        engine = processEngine;
        runtime = new GrpcRuntime(processEngine, settings, chain);
        if (autoStart) {
            try {
                start();
            } catch (RuntimeException e) {
                runtime.close();
                runtime = null;
                engine = null;
                throw e;
            }
        }
    }

    /** Binds and starts the server; only needed with {@link #setAutoStart(boolean) autoStart=false}. */
    public synchronized void start() {
        try {
            runtime().start();
        } catch (IOException e) {
            throw new IllegalStateException(
                    "The gRPC external task server cannot listen on " + host + ":" + port + ": " + e.getMessage(), e);
        }
    }

    /**
     * The service, with the plugin's authentication in front of it, for a gRPC server of your own. Run that
     * server's calls on {@link #executor()} (or another executor that does not block the I/O threads).
     */
    public ServerServiceDefinition serviceDefinition() {
        return runtime().definition();
    }

    /** The executor the plugin's own server runs calls on. */
    public Executor executor() {
        return runtime().executor();
    }

    /** The port the server listens on (useful with port 0), or -1 when it is not started. */
    public int getPort() {
        return runtime == null ? -1 : runtime.port();
    }

    /** Fetch streams that are open right now (not completed, failed or cancelled). */
    public int openStreams() {
        return runtime().openStreams();
    }

    /** Fetch requests waiting for tasks right now. */
    public int pendingRequests() {
        return runtime().pendingRequests();
    }

    /** The engine this plugin was built into. */
    public ProcessEngine engine() {
        if (engine == null) {
            throw new IllegalStateException("GrpcExternalTasksPlugin is not part of a built engine yet");
        }
        return engine;
    }

    private GrpcRuntime runtime() {
        GrpcRuntime r = runtime;
        if (r == null) {
            throw new IllegalStateException("GrpcExternalTasksPlugin is not part of a built engine yet");
        }
        return r;
    }

    /** Stops the server and fails the waiting requests with UNAVAILABLE. Idempotent. */
    @Override
    public synchronized void close() {
        if (runtime != null) {
            runtime.close();
        }
    }
}
