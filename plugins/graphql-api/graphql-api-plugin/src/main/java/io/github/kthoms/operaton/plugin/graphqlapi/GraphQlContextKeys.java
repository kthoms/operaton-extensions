/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

/** Keys of the GraphQL context the plugin reads. */
public final class GraphQlContextKeys {

    /** The {@link AuthenticatedUser} an operation runs as; required for every operation. */
    public static final String AUTHENTICATED_USER = "operaton.graphql.authenticated-user";

    private GraphQlContextKeys() {}
}
