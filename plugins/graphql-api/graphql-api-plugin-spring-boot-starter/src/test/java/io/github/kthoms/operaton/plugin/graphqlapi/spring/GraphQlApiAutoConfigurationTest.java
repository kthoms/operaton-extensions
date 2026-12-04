/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import static org.assertj.core.api.Assertions.assertThat;

import graphql.execution.instrumentation.Instrumentation;
import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiPlugin;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiSettings;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.springframework.graphql.server.WebGraphQlRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.LinkedMultiValueMap;

class GraphQlApiAutoConfigurationTest {

    private static final String SECURITY = "org.springframework.security.core.context.SecurityContextHolder";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(GraphQlApiAutoConfiguration.class));

    @Test
    void registersThePluginWithTheBoundProperties() {
        runner.withPropertyValues(
                        "operaton.extensions.plugin.graphql-api.default-page-size=20",
                        "operaton.extensions.plugin.graphql-api.max-page-size=200")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(GraphQlApiPlugin.class)
                            .hasSingleBean(RuntimeWiringConfigurer.class);
                    assertThat(context.getBean(GraphQlApiPlugin.class)
                                    .settings()
                                    .defaultPageSize())
                            .isEqualTo(20);
                    assertThat(context.getBean(GraphQlApiPlugin.class)
                                    .settings()
                                    .maxPageSize())
                            .isEqualTo(200);
                });
    }

    @Test
    void theLimitsAndTheAuthorizationOptInAreBoundAndTheInstrumentationIsRegistered() {
        runner.withPropertyValues(
                        "operaton.extensions.plugin.graphql-api.max-query-depth=7",
                        "operaton.extensions.plugin.graphql-api.max-query-complexity=700",
                        "operaton.extensions.plugin.graphql-api.allowed-object-types=a.B,c.D",
                        "operaton.extensions.plugin.graphql-api.allow-without-authorization=true")
                .run(context -> {
                    GraphQlApiSettings settings =
                            context.getBean(GraphQlApiPlugin.class).settings();
                    assertThat(settings.maxQueryDepth()).isEqualTo(7);
                    assertThat(settings.maxQueryComplexity()).isEqualTo(700);
                    assertThat(settings.allowedObjectTypes()).containsExactlyInAnyOrder("a.B", "c.D");
                    assertThat(context).hasSingleBean(Instrumentation.class);
                });
    }

    @Test
    void theSafeDefaultsApplyWithoutConfiguration() {
        runner.run(context -> {
            GraphQlApiSettings settings =
                    context.getBean(GraphQlApiPlugin.class).settings();
            assertThat(settings.maxQueryDepth()).isEqualTo(15);
            assertThat(settings.maxQueryComplexity()).isEqualTo(5000);
            assertThat(settings.allowedObjectTypes()).isEmpty();
        });
    }

    @Test
    void theAuthorizationOptInIsOffByDefaultAndBoundWhenSet() {
        // the engine refuses to start without authorization unless the plugin has the opt-in
        for (boolean optIn : new boolean[] {false, true}) {
            runner.withPropertyValues("operaton.extensions.plugin.graphql-api.allow-without-authorization=" + optIn)
                    .run(context -> {
                        GraphQlApiPlugin plugin = context.getBean(GraphQlApiPlugin.class);
                        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
                        cfg.setJdbcUrl("jdbc:h2:mem:optin-" + optIn + ";DB_CLOSE_DELAY=1000");
                        cfg.setProcessEngineName("optin-" + optIn);
                        cfg.setJobExecutorActivate(false);
                        cfg.getProcessEnginePlugins().add(plugin);
                        if (optIn) {
                            ProcessEngine engine = cfg.buildProcessEngine();
                            assertThat(plugin.engine()).isSameAs(engine);
                            engine.close();
                        } else {
                            org.assertj.core.api.Assertions.assertThatThrownBy(cfg::buildProcessEngine)
                                    .isInstanceOf(IllegalStateException.class)
                                    .hasMessageContaining("authorization disabled");
                        }
                    });
        }
    }

    @Test
    void backsOffWhenDisabled() {
        runner.withPropertyValues("operaton.extensions.plugin.graphql-api.enabled=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean(GraphQlApiPlugin.class)
                        .doesNotHaveBean(RuntimeWiringConfigurer.class)
                        .doesNotHaveBean(BuiltInAuthenticator.class)
                        .doesNotHaveBean(Instrumentation.class));
    }

    @Test
    void backsOffForAUserDefinedPlugin() {
        GraphQlApiPlugin own = new GraphQlApiPlugin();
        runner.withBean(GraphQlApiPlugin.class, () -> own)
                .run(context ->
                        assertThat(context.getBean(GraphQlApiPlugin.class)).isSameAs(own));
    }

    @Test
    void withSpringSecurityTheSecurityContextAuthenticatesAndNoBasicFilterIsRegistered() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(BuiltInAuthenticator.class);
            assertThat(context).doesNotHaveBean(GraphQlAuthenticator.class);
            assertThat(context).doesNotHaveBean(FilterRegistrationBean.class);
        });
    }

    @Test
    void withoutSpringSecurityHttpBasicProtectsThePath() {
        runner.withClassLoader(new FilteredClassLoader(SECURITY)).run(context -> {
            assertThat(context).hasSingleBean(BuiltInAuthenticator.class);
            assertThat(context).doesNotHaveBean(GraphQlAuthenticator.class);
            FilterRegistrationBean<?> filter = context.getBean(FilterRegistrationBean.class);
            assertThat(filter.getUrlPatterns()).containsExactly("/graphql");
        });
    }

    @Test
    void theBasicFilterFollowsAConfiguredPath() {
        runner.withClassLoader(new FilteredClassLoader(SECURITY))
                .withPropertyValues("spring.graphql.http.path=/api/graphql")
                .run(context -> assertThat(
                                context.getBean(FilterRegistrationBean.class).getUrlPatterns())
                        .containsExactly("/api/graphql"));
    }

    @Test
    void basicAuthenticationCanBeSwitchedOff() {
        runner.withClassLoader(new FilteredClassLoader(SECURITY))
                .withPropertyValues("operaton.extensions.plugin.graphql-api.authentication.basic.enabled=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean(FilterRegistrationBean.class)
                        .doesNotHaveBean(BuiltInAuthenticator.class));
    }

    private static WebGraphQlRequest request(Map<String, Object> attributes) {
        return new WebGraphQlRequest(
                URI.create("http://localhost/graphql"),
                new HttpHeaders(),
                new LinkedMultiValueMap<>(),
                null,
                attributes,
                Map.of("query", "{ processDefinitions { key } }"),
                "1",
                Locale.ENGLISH);
    }

    @Test
    void anUnorderedCustomAuthenticatorIsAskedBeforeTheBuiltInBasicOne() {
        AuthenticatedUser basic = new AuthenticatedUser("basic-user", List.of(), List.of());
        AuthenticatedUser custom = new AuthenticatedUser("custom-user", List.of(), List.of());
        WebGraphQlRequest request = request(Map.of(BasicAuthenticationFilter.USER_ATTRIBUTE, basic));

        runner.withClassLoader(new FilteredClassLoader(SECURITY))
                .run(context -> assertThat(
                                context.getBean(GraphQlApiInterceptor.class).authenticate(request))
                        .hasValue(basic));
        runner.withClassLoader(new FilteredClassLoader(SECURITY))
                .withBean("customAuthenticator", GraphQlAuthenticator.class, () -> r -> Optional.of(custom))
                .run(context -> assertThat(
                                context.getBean(GraphQlApiInterceptor.class).authenticate(request))
                        .hasValue(custom));
    }

    @Test
    void httpBasicCredentialsOfAnEngineUserAuthenticateTheRequestThroughTheBuiltInChain() throws Exception {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        plugin.setAllowWithoutAuthorization(true); // an in-memory engine of this test
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setJdbcUrl("jdbc:h2:mem:basic-mode;DB_CLOSE_DELAY=1000");
        cfg.setProcessEngineName("basic-mode");
        cfg.setJobExecutorActivate(false);
        cfg.getProcessEnginePlugins().add(plugin);
        ProcessEngine engine = cfg.buildProcessEngine();
        try {
            var identity = engine.getIdentityService();
            identity.saveGroup(identity.newGroup("sales"));
            var alice = identity.newUser("alice");
            alice.setPassword("s3cret-Pass");
            identity.saveUser(alice);
            identity.createMembership("alice", "sales");

            runner.withClassLoader(new FilteredClassLoader(SECURITY))
                    .withBean(GraphQlApiPlugin.class, () -> plugin)
                    .run(context -> {
                        var filter = (jakarta.servlet.Filter)
                                context.getBean(FilterRegistrationBean.class).getFilter();
                        MockHttpServletRequest http = new MockHttpServletRequest("POST", "/graphql");
                        http.addHeader(
                                "Authorization",
                                "Basic "
                                        + Base64.getEncoder()
                                                .encodeToString("alice:s3cret-Pass".getBytes(StandardCharsets.UTF_8)));
                        filter.doFilter(http, new MockHttpServletResponse(), new MockFilterChain());
                        Map<String, Object> attributes = new java.util.HashMap<>();
                        java.util.Collections.list(http.getAttributeNames())
                                .forEach(n -> attributes.put(n, http.getAttribute(n)));

                        Optional<AuthenticatedUser> user =
                                context.getBean(GraphQlApiInterceptor.class).authenticate(request(attributes));

                        assertThat(user).hasValue(new AuthenticatedUser("alice", List.of("sales"), List.of()));
                    });
        } finally {
            engine.close();
        }
    }
}
