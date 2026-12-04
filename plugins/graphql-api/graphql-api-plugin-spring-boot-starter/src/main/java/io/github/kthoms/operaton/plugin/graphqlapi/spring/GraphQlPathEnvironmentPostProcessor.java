/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Sets two defaults for Spring for GraphQL (an explicitly set property wins; nothing is touched while
 * {@code operaton.extensions.plugin.graphql-api.enabled=false}): {@code spring.graphql.http.path} from
 * {@code operaton.extensions.plugin.graphql-api.path}, and {@code spring.graphql.schema.introspection.enabled=false}
 * so that the schema is not public unless the application says so.
 */
class GraphQlPathEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String SOURCE_NAME = "operatonGraphQlApiPath";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!environment.getProperty("operaton.extensions.plugin.graphql-api.enabled", Boolean.class, true)) {
            return;
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        String path = environment.getProperty("operaton.extensions.plugin.graphql-api.path");
        if (path != null && !path.isBlank()) {
            defaults.put("spring.graphql.http.path", path);
        }
        defaults.put("spring.graphql.schema.introspection.enabled", "false");
        environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, defaults));
    }
}
