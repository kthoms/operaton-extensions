/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.AuthenticationRequest;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcAuthenticationException;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcAuthenticator;
import io.grpc.Context;
import io.grpc.Contexts;
import io.grpc.Grpc;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticates every call before the service sees it and puts the result into the gRPC {@link Context}
 * ({@link #USER}); an empty value means an anonymous call, which is only let through when anonymous access
 * is allowed. Credentials that are present but wrong never fall through to anonymous access. Runs on the
 * server's executor, so authenticators may query the engine.
 */
public final class AuthInterceptor implements ServerInterceptor {

    /** The authenticated user of the current call; the value is empty for an allowed anonymous call. */
    public static final Context.Key<Optional<AuthenticatedUser>> USER = Context.key("operaton-authenticated-user");

    private static final Logger LOG = LoggerFactory.getLogger(AuthInterceptor.class);

    private final List<GrpcAuthenticator> authenticators;
    private final boolean allowAnonymous;

    public AuthInterceptor(List<GrpcAuthenticator> authenticators, boolean allowAnonymous) {
        this.authenticators = List.copyOf(authenticators);
        this.allowAnonymous = allowAnonymous;
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        Optional<AuthenticatedUser> user;
        try {
            user = authenticate(new AuthenticationRequest(headers, peerCertificate(call)));
        } catch (GrpcAuthenticationException e) {
            logFailedAuthentication(call);
            return close(call, Status.UNAUTHENTICATED.withDescription(e.getMessage()));
        } catch (RuntimeException e) {
            LOG.error("an authenticator failed: {}", Failures.describe(e));
            return close(call, Status.INTERNAL.withDescription("authentication failed, see the server log"));
        }
        if (user.isEmpty() && !allowAnonymous) {
            logFailedAuthentication(call);
            return close(call, Status.UNAUTHENTICATED.withDescription("authentication required"));
        }
        return Contexts.interceptCall(Context.current().withValue(USER, user), call, headers, next);
    }

    private static final long LOG_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final int MAX_TRACKED_PEERS = 1000;

    /** The peers a failure was logged for, least recently used first; the oldest is forgotten past the limit. */
    private final Map<String, Long> lastLogged = new LinkedHashMap<>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > MAX_TRACKED_PEERS;
        }
    };

    /**
     * A failed authentication is a WARN with the peer address and the method, at most once a minute per peer
     * address (a brute force must not flood the log). Never the credential.
     */
    private void logFailedAuthentication(ServerCall<?, ?> call) {
        SocketAddress remote = call.getAttributes().get(Grpc.TRANSPORT_ATTR_REMOTE_ADDR);
        String peer = remote instanceof InetSocketAddress inet && inet.getAddress() != null
                ? inet.getAddress().getHostAddress()
                : String.valueOf(remote);
        long now = System.nanoTime();
        synchronized (lastLogged) {
            Long previous = lastLogged.get(peer);
            if (previous != null && now - previous < LOG_INTERVAL_NANOS) {
                return;
            }
            lastLogged.put(peer, now);
        }
        LOG.warn(
                "authentication failed for a call to {} from {} (further failures from this address are not logged for a minute)",
                call.getMethodDescriptor().getFullMethodName(),
                peer);
    }

    Optional<AuthenticatedUser> authenticate(AuthenticationRequest request) throws GrpcAuthenticationException {
        for (GrpcAuthenticator authenticator : authenticators) {
            Optional<AuthenticatedUser> user = authenticator.authenticate(request);
            if (user.isPresent()) {
                return user;
            }
        }
        return Optional.empty();
    }

    private static Optional<X509Certificate> peerCertificate(ServerCall<?, ?> call) {
        SSLSession session = call.getAttributes().get(Grpc.TRANSPORT_ATTR_SSL_SESSION);
        if (session == null) {
            return Optional.empty();
        }
        try {
            Certificate[] chain = session.getPeerCertificates();
            if (chain.length > 0 && chain[0] instanceof X509Certificate certificate) {
                return Optional.of(certificate);
            }
        } catch (SSLPeerUnverifiedException e) {
            // OPTIONAL client authentication and the client sent no certificate
        }
        return Optional.empty();
    }

    private static <ReqT, RespT> ServerCall.Listener<ReqT> close(ServerCall<ReqT, RespT> call, Status status) {
        call.close(status, new Metadata());
        return new ServerCall.Listener<>() {};
    }
}
