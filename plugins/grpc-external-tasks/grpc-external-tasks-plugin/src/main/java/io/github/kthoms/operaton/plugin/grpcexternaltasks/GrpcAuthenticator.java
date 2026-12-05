/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import java.util.Optional;

/**
 * Decides who a call is. Register implementations with
 * {@link GrpcExternalTasksPlugin#setAuthenticators(java.util.List)} (Spring Boot: beans of this type); they
 * are asked in order, before the built-in bearer token and client certificate authenticators, and the first
 * that returns a user wins.
 *
 * <p>Return {@link Optional#empty()} when the call carries no credentials of your kind, so the next
 * authenticator is asked. Throw {@link GrpcAuthenticationException} when it does carry them and they are
 * wrong: the call then fails with UNAUTHENTICATED and no other authenticator is asked. Implementations must
 * be thread-safe and must not block for long: they run on a thread of the server's executor. The returned
 * {@link AuthenticatedUser} should come from {@link AuthenticatedUser#forUser}.
 */
@FunctionalInterface
public interface GrpcAuthenticator {

    Optional<AuthenticatedUser> authenticate(AuthenticationRequest request) throws GrpcAuthenticationException;
}
