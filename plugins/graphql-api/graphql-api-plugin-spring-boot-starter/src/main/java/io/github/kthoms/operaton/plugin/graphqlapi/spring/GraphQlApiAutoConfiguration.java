/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import graphql.execution.instrumentation.Instrumentation;
import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiPlugin;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;

/**
 * Registers the {@link GraphQlApiPlugin} (the Operaton Spring Boot starter adds every
 * {@code ProcessEnginePlugin} bean to the engine), plugs its data fetchers into Spring for GraphQL and
 * authenticates requests: through Spring Security when it is on the classpath, otherwise through HTTP
 * Basic against the engine's identity service. Set
 * {@code operaton.extensions.plugin.graphql-api.enabled=false} to switch the API off.
 */
@AutoConfiguration(beforeName = "org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration")
@ConditionalOnClass(GraphQlApiPlugin.class)
@ConditionalOnProperty(
        prefix = "operaton.extensions.plugin.graphql-api",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(GraphQlApiProperties.class)
public class GraphQlApiAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public GraphQlApiPlugin graphQlApiPlugin(GraphQlApiProperties properties) {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        plugin.setDefaultPageSize(properties.getDefaultPageSize());
        plugin.setMaxPageSize(properties.getMaxPageSize());
        plugin.setMaxQueryDepth(properties.getMaxQueryDepth());
        plugin.setMaxQueryComplexity(properties.getMaxQueryComplexity());
        plugin.setAllowedObjectTypes(properties.getAllowedObjectTypes());
        plugin.setAllowWithoutAuthorization(properties.isAllowWithoutAuthorization());
        return plugin;
    }

    @Bean
    public RuntimeWiringConfigurer operatonGraphQlWiring(GraphQlApiPlugin plugin) {
        return plugin::configureWiring;
    }

    /** The depth and complexity limits, the same instrumentation the plain plugin applies. */
    @Bean
    public Instrumentation operatonGraphQlLimits(GraphQlApiPlugin plugin) {
        return plugin.instrumentation();
    }

    @Bean
    public GraphQlApiExceptionResolver operatonGraphQlExceptionResolver() {
        return new GraphQlApiExceptionResolver();
    }

    @Bean
    public GraphQlApiInterceptor operatonGraphQlInterceptor(
            ObjectProvider<GraphQlAuthenticator> userAuthenticators,
            ObjectProvider<BuiltInAuthenticator> builtInAuthenticators) {
        return new GraphQlApiInterceptor(
                userAuthenticators.orderedStream().toList(),
                builtInAuthenticators.orderedStream().toList());
    }

    /** Spring Security authenticates the request; the user is its principal. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.security.core.context.SecurityContextHolder")
    static class SpringSecurityAuthentication {

        @Bean
        BuiltInAuthenticator springSecurityAuthenticator(GraphQlApiPlugin plugin) {
            return request ->
                    SpringSecurityPrincipal.userId().map(userId -> AuthenticatedUser.forUser(plugin.engine(), userId));
        }
    }

    /** HTTP Basic against the engine's identity service, for an application without Spring Security. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingClass("org.springframework.security.core.context.SecurityContextHolder")
    @ConditionalOnBooleanProperty(
            name = "operaton.extensions.plugin.graphql-api.authentication.basic.enabled",
            matchIfMissing = true)
    static class BasicAuthentication {

        @Bean
        BuiltInAuthenticator basicAuthenticator() {
            return request -> Optional.ofNullable(request.getAttributes().get(BasicAuthenticationFilter.USER_ATTRIBUTE))
                    .map(AuthenticatedUser.class::cast);
        }

        @Bean
        FilterRegistrationBean<BasicAuthenticationFilter> operatonGraphQlBasicFilter(
                GraphQlApiPlugin plugin, GraphQlApiProperties properties, Environment environment) {
            String path = environment.getProperty("spring.graphql.http.path", properties.getPath());
            FilterRegistrationBean<BasicAuthenticationFilter> registration =
                    new FilterRegistrationBean<>(new BasicAuthenticationFilter(
                            plugin, properties.getAuthentication().getBasic().getRealm()));
            registration.setUrlPatterns(List.of(path));
            registration.setName("operatonGraphQlBasicAuthentication");
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 100);
            return registration;
        }
    }
}
