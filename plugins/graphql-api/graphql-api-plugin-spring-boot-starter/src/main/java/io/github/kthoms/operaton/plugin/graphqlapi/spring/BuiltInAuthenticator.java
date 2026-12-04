/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import java.util.Optional;
import org.springframework.graphql.server.WebGraphQlRequest;

/**
 * An authenticator the starter provides (Spring Security principal, HTTP Basic). Deliberately not a
 * {@link GraphQlAuthenticator}: the interceptor asks every user-declared {@link GraphQlAuthenticator} first,
 * whatever its {@code @Order}, and these only afterwards.
 */
@FunctionalInterface
interface BuiltInAuthenticator {

    Optional<AuthenticatedUser> authenticate(WebGraphQlRequest request);
}
