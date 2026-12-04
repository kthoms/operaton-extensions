/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import java.util.Optional;
import org.springframework.graphql.server.WebGraphQlRequest;

/**
 * Tells who sent a GraphQL request. Declare a bean of this type to plug in your own authentication
 * (a JWT, a gateway header, ...): the beans are asked in order and the first non-empty answer wins. A
 * request nobody authenticates fails with UNAUTHORIZED.
 */
@FunctionalInterface
public interface GraphQlAuthenticator {

    /** The user the request was authenticated as, or empty when this authenticator does not know it. */
    Optional<AuthenticatedUser> authenticate(WebGraphQlRequest request);
}
