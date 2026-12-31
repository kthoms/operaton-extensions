/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminConnectionConfig;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminPlugin;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminRegistry;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.AbstractKeycloakAdminDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserCreateDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class KeycloakAdminAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.keycloak-admin.";
    private static final String[] MINIMAL = {
        P + "connections.hr.server-url=https://sso.example.org",
        P + "connections.hr.realm=acme",
        P + "connections.hr.client-id=operaton",
        P + "connections.hr.client-secret=test-secret-not-real"
    };

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KeycloakAdminAutoConfiguration.class));

    @Test
    void bindsEveryPropertyAndRegistersPluginAndOneDelegatePerOperation() {
        runner.withPropertyValues(
                        P + "default-connection=hr",
                        P + "string-variable-limit=4000",
                        P + "connections.hr.server-url=https://sso.example.org/",
                        P + "connections.hr.realm=acme",
                        P + "connections.hr.auth-realm=master",
                        P + "connections.hr.client-id=operaton",
                        P + "connections.hr.client-secret=test-secret-not-real",
                        P + "connections.hr.connect-timeout=PT3S",
                        P + "connections.hr.request-timeout=PT15S",
                        P + "connections.hr.max-retries=4",
                        P + "connections.hr.retry-delay=PT1S",
                        P + "connections.hr.max-retry-wait=PT30S",
                        P + "connections.hr.max-call-duration=PT1M",
                        P + "connections.hr.allowed-roles=employee,reader",
                        P + "connections.hr.allowed-group-paths[0]=/departments/engineering",
                        P + "connections.hr.allowed-group-paths[1]=/departments/sales",
                        P + "connections.hr.allow-email-verified=true",
                        P + "connections.lab.server-url=http://keycloak.lab:8080",
                        P + "connections.lab.allow-insecure-http=true",
                        P + "connections.lab.realm=lab",
                        P + "connections.lab.client-id=operaton",
                        P + "connections.lab.client-secret=test-secret-not-real")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(KeycloakAdminPlugin.class);
                    assertThat(context.getBeansOfType(AbstractKeycloakAdminDelegate.class))
                            .hasSize(13);
                    assertThat(context).hasBean("userCreateDelegate").hasBean("userLogoutDelegate");
                    KeycloakAdminRegistry registry = context.getBean(KeycloakAdminRegistry.class);
                    assertThat(registry.connection(null).name()).isEqualTo("hr");
                    assertThat(registry.connection("lab").realm()).isEqualTo("lab");
                    assertThat(registry.stringVariableLimit()).isEqualTo(4000);
                    assertThat(context.getBean(KeycloakAdminPlugin.class).getRegistry())
                            .isSameAs(registry);
                    KeycloakAdminConnectionConfig hr = context.getBean(KeycloakAdminProperties.class)
                            .getConnections()
                            .get("hr");
                    assertThat(hr.getServerUrl()).isEqualTo("https://sso.example.org");
                    assertThat(hr.getRealm()).isEqualTo("acme");
                    assertThat(hr.getAuthRealm()).isEqualTo("master");
                    assertThat(hr.getClientId()).isEqualTo("operaton");
                    assertThat(hr.getClientSecret()).isEqualTo("test-secret-not-real");
                    assertThat(hr.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(hr.getRequestTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(hr.getMaxRetries()).isEqualTo(4);
                    assertThat(hr.getRetryDelay()).isEqualTo(Duration.ofSeconds(1));
                    assertThat(hr.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(30));
                    assertThat(hr.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(1));
                    assertThat(hr.getAllowedRoles()).containsExactly("employee", "reader");
                    assertThat(hr.getAllowedGroupPaths())
                            .containsExactly("/departments/engineering", "/departments/sales");
                    assertThat(hr.isAllowEmailVerified()).isTrue();
                    assertThat(context.getBean(KeycloakAdminProperties.class)
                                    .getConnections()
                                    .get("lab")
                                    .isAllowInsecureHttp())
                            .isTrue();
                });
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndIsChecked() {
        runner.withPropertyValues(MINIMAL)
                .run(context -> assertThat(
                                context.getBean(KeycloakAdminRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        for (String value : new String[] {"0", "4001"}) {
            runner.withPropertyValues(MINIMAL)
                    .withPropertyValues(P + "string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void refusesToStartWithoutConnections() {
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("No Keycloak connection configured"));
    }

    @Test
    void refusesToStartWithAnInvalidConnectionWithoutEchoingTheSecret() {
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues(P + "connections.hr.server-url=http://sso.example.org")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("server-url uses http to a host other than localhost")
                        .satisfies(failure -> assertThat(failure.toString()).doesNotContain("test-secret-not-real")));
    }

    @Test
    void anOwnDelegateBeanReplacesTheDefault() {
        runner.withPropertyValues(MINIMAL)
                .withBean(
                        "myCreate",
                        UserCreateDelegate.class,
                        () -> new UserCreateDelegate(
                                new KeycloakAdminRegistry(java.util.Map.of("own", ownConnection()), null)))
                .run(context -> {
                    assertThat(context).hasSingleBean(UserCreateDelegate.class);
                    assertThat(context).doesNotHaveBean("userCreateDelegate");
                });
    }

    private static KeycloakAdminConnectionConfig ownConnection() {
        KeycloakAdminConnectionConfig config = new KeycloakAdminConnectionConfig();
        config.setServerUrl("https://own.example.org");
        config.setRealm("own");
        config.setClientId("own");
        config.setClientSecret("own-secret-not-real");
        return config;
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(KeycloakAdminPlugin.class)
                        .doesNotHaveBean(KeycloakAdminRegistry.class));
    }

    @Test
    void theAllowListsAreEmptyByDefaultWhichRefusesEveryRoleAndGroupChange() {
        runner.withPropertyValues(MINIMAL).run(context -> {
            assertThat(context).hasNotFailed();
            KeycloakAdminConnectionConfig hr = context.getBean(KeycloakAdminProperties.class)
                    .getConnections()
                    .get("hr");
            assertThat(hr.getAllowedRoles()).isEmpty();
            assertThat(hr.getAllowedGroupPaths()).isEmpty();
        });
    }

    @Test
    void theSingleStarBindsAsAllowAllAndClientRolesAreClientIdSlashRole() {
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues(P + "connections.hr.allowed-roles=*", P + "connections.hr.allowed-group-paths[0]=*")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    KeycloakAdminConnectionConfig hr = context.getBean(KeycloakAdminProperties.class)
                            .getConnections()
                            .get("hr");
                    assertThat(hr.getAllowedRoles()).containsExactly(KeycloakAdminConnectionConfig.ALLOW_ALL);
                    assertThat(hr.getAllowedGroupPaths()).containsExactly(KeycloakAdminConnectionConfig.ALLOW_ALL);
                });
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues(
                        P + "connections.hr.allowed-roles[0]=employee",
                        P + "connections.hr.allowed-roles[1]=intranet/reader")
                .run(context -> assertThat(context.getBean(KeycloakAdminProperties.class)
                                .getConnections()
                                .get("hr")
                                .getAllowedRoles())
                        .containsExactly("employee", "intranet/reader"));
    }

    @Test
    void refusesToStartWhenTheStarIsOneOfSeveralEntriesOrAClientRoleEntryIsMalformed() {
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues(P + "connections.hr.allowed-roles=employee,*")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("allowed-roles: '*' allows everything and must be the only entry"));
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues(
                        P + "connections.hr.allowed-group-paths[0]=*",
                        P + "connections.hr.allowed-group-paths[1]=/staff")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "allowed-group-paths: '*' allows everything and must be the only entry"));
        runner.withPropertyValues(MINIMAL)
                .withPropertyValues(P + "connections.hr.allowed-roles=intranet/")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("allowed-roles must hold role names"));
    }
}
