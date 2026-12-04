/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.graphqlapi.AuthenticatedUser;
import io.github.kthoms.operaton.plugin.graphqlapi.GraphQlApiPlugin;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** The Basic filter against a real engine's identity service. */
class BasicAuthenticationFilterTest {

    static ProcessEngine engine;
    static BasicAuthenticationFilter filter;

    @BeforeAll
    static void startEngine() {
        GraphQlApiPlugin plugin = new GraphQlApiPlugin();
        plugin.setAllowWithoutAuthorization(true); // an in-memory engine of this test, no authorization needed
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setJdbcUrl("jdbc:h2:mem:basic-filter;DB_CLOSE_DELAY=1000");
        cfg.setProcessEngineName("basic-filter");
        cfg.setJobExecutorActivate(false);
        cfg.getProcessEnginePlugins().add(plugin);
        engine = cfg.buildProcessEngine();
        var identity = engine.getIdentityService();
        identity.saveGroup(identity.newGroup("sales"));
        var user = identity.newUser("alice");
        user.setPassword("s3cret-Pass");
        identity.saveUser(user);
        identity.createMembership("alice", "sales");
        // a failed login locks the account for a while (engine brute-force protection): wrong passwords use their own
        // user
        var dave = identity.newUser("dave");
        dave.setPassword("d4ve-Secret");
        identity.saveUser(dave);
        assertThat(identity.checkPassword("alice", "s3cret-Pass")).isTrue();
        filter = new BasicAuthenticationFilter(plugin, "Test realm");
    }

    @AfterAll
    static void stopEngine() {
        engine.close();
    }

    private static String basic(String credentials) {
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    private MockHttpServletResponse call(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void validCredentialsPassAndCarryTheUserWithItsGroups() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/graphql");
        request.addHeader("Authorization", basic("alice:s3cret-Pass"));

        MockHttpServletResponse response = call(request);

        assertThat(response.getStatus()).isEqualTo(200);
        AuthenticatedUser user = (AuthenticatedUser) request.getAttribute(BasicAuthenticationFilter.USER_ATTRIBUTE);
        assertThat(user.userId()).isEqualTo("alice");
        assertThat(user.groupIds()).containsExactly("sales");
    }

    @Test
    void aPasswordMayContainAColon() throws Exception {
        var identity = engine.getIdentityService();
        var user = identity.newUser("carol");
        user.setPassword("a:b:c-Pass1");
        identity.saveUser(user);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/graphql");
        request.addHeader("Authorization", basic("carol:a:b:c-Pass1"));

        assertThat(call(request).getStatus()).isEqualTo(200);
        identity.deleteUser("carol");
    }

    @Test
    void missingWrongOrMalformedCredentialsAreChallenged() throws Exception {
        for (String header : new String[] {
            null, basic("dave:wrong"), basic("nobody:x"), basic(":x"), basic("no-colon"), "Basic !!!", "Bearer abc"
        }) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/graphql");
            if (header != null) {
                request.addHeader("Authorization", header);
            }

            MockHttpServletResponse response = call(request);

            assertThat(response.getStatus()).as("header " + header).isEqualTo(401);
            assertThat(response.getHeader("WWW-Authenticate")).startsWith("Basic realm=\"Test realm\"");
            assertThat(request.getAttribute(BasicAuthenticationFilter.USER_ATTRIBUTE))
                    .isNull();
        }
    }
}
