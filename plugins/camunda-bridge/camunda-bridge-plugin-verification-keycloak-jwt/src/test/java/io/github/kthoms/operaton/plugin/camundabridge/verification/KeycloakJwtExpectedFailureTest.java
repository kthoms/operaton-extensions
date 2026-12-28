/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * Expected-failure test, the evidence behind the {@code except camunda-platform-7-keycloak-jwt} line of
 * {@code verified-extensions.txt}: the released JWT filter cannot run on the bridge.
 *
 * <p>Both of its classes extend classes of the Camunda web applications and REST API ({@code camunda-webapp-jakarta},
 * {@code camunda-engine-rest-jakarta}), which the bridge does not mirror and which are no part of the claim: the
 * extension plugs into the Camunda Cockpit, Tasklist and Admin applications and their REST authentication, and those
 * run on Camunda's own engine classes. The bridge has no such classes, so loading either class fails with the
 * {@code NoClassDefFoundError} below. This test fails the day a class of those packages appears on the bridge's
 * class path (then the extension is to be verified, not excepted).
 */
class KeycloakJwtExpectedFailureTest {

    private static final String FILTER = "org.camunda.bpm.extension.keycloak.auth.KeycloakJwtAuthenticationFilter";
    private static final String PROVIDER = "org.camunda.bpm.extension.keycloak.auth.KeycloakJwtAuthenticationProvider";

    @Test
    void theCamundaWebappAndRestClassesTheFilterExtendsAreNotOnTheClassPath() {
        assertThatThrownBy(() ->
                        Class.forName("org.camunda.bpm.webapp.impl.security.auth.ContainerBasedAuthenticationFilter"))
                .isExactlyInstanceOf(ClassNotFoundException.class);
        assertThatThrownBy(() -> Class.forName(
                        "org.camunda.bpm.engine.rest.security.auth.impl.ContainerBasedAuthenticationProvider"))
                .isExactlyInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void filterFailsToLoadForTheMissingWebappSuperclass() {
        assertThatThrownBy(() -> Class.forName(FILTER))
                .isExactlyInstanceOf(NoClassDefFoundError.class)
                .hasMessageContaining("org/camunda/bpm/webapp/impl/security/auth/ContainerBasedAuthenticationFilter");
    }

    @Test
    void providerFailsToLoadForTheMissingRestSuperclass() {
        assertThatThrownBy(() -> Class.forName(PROVIDER))
                .isExactlyInstanceOf(NoClassDefFoundError.class)
                .hasMessageContaining(
                        "org/camunda/bpm/engine/rest/security/auth/impl/ContainerBasedAuthenticationProvider");
    }

    @Test
    void theClassesAreInTheReleasedJar() {
        // the failures above are those of the released jar's classes, not of a typo in a class name
        for (String type : new String[] {FILTER, PROVIDER}) {
            java.net.URL url = getClass().getClassLoader().getResource(type.replace('.', '/') + ".class");
            assertThat(url).as(type).isNotNull();
            assertThat(url.toString()).contains("camunda-platform-7-keycloak-jwt-7.24.0.jar");
        }
    }
}
