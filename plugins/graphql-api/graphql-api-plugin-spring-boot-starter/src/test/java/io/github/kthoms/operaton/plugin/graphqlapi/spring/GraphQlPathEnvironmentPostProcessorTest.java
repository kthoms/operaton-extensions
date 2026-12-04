/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class GraphQlPathEnvironmentPostProcessorTest {

    private final GraphQlPathEnvironmentPostProcessor processor = new GraphQlPathEnvironmentPostProcessor();

    @Test
    void mapsThePluginPathOntoSpringGraphQl() {
        MockEnvironment env =
                new MockEnvironment().withProperty("operaton.extensions.plugin.graphql-api.path", "/api/gql");

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("spring.graphql.http.path")).isEqualTo("/api/gql");
    }

    @Test
    void anExplicitSpringGraphQlPathWins() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("operaton.extensions.plugin.graphql-api.path", "/api/gql")
                .withProperty("spring.graphql.http.path", "/explicit");

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("spring.graphql.http.path")).isEqualTo("/explicit");
    }

    @Test
    void introspectionIsOffByDefault() {
        MockEnvironment env = new MockEnvironment();

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("spring.graphql.schema.introspection.enabled"))
                .isEqualTo("false");
    }

    @Test
    void anExplicitIntrospectionSettingWins() {
        MockEnvironment env = new MockEnvironment().withProperty("spring.graphql.schema.introspection.enabled", "true");

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("spring.graphql.schema.introspection.enabled"))
                .isEqualTo("true");
    }

    @Test
    void nothingIsTouchedWhileThePluginIsDisabled() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("operaton.extensions.plugin.graphql-api.enabled", "false")
                .withProperty("operaton.extensions.plugin.graphql-api.path", "/api/gql");

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("spring.graphql.http.path")).isNull();
        assertThat(env.getProperty("spring.graphql.schema.introspection.enabled"))
                .isNull();
    }

    @Test
    void withoutThePropertySpringsDefaultStays() {
        MockEnvironment env = new MockEnvironment();

        processor.postProcessEnvironment(env, null);

        assertThat(env.getProperty("spring.graphql.http.path")).isNull();
    }
}
