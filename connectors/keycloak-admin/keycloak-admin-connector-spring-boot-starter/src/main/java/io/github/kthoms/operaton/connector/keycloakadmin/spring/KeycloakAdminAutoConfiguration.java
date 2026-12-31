/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.spring;

import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminPlugin;
import io.github.kthoms.operaton.connector.keycloakadmin.KeycloakAdminRegistry;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserClientRolesAddDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserClientRolesRemoveDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserCreateDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserDeleteDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserDisableDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserExecuteActionsEmailDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserFindDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserGroupsAddDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserGroupsRemoveDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserLogoutDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserRealmRolesAddDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserRealmRolesRemoveDelegate;
import io.github.kthoms.operaton.connector.keycloakadmin.delegate.UserUpdateDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Keycloak connections from {@code operaton.extensions.connector.keycloak-admin.*}, the engine
 * plugin that hands them to the connectors, and the delegate beans {@code userCreateDelegate}, {@code userUpdateDelegate}, {@code userDisableDelegate}, {@code userDeleteDelegate}, {@code userFindDelegate}, {@code userGroupsAddDelegate}, {@code userGroupsRemoveDelegate}, {@code userRealmRolesAddDelegate}, {@code userRealmRolesRemoveDelegate}, {@code userClientRolesAddDelegate}, {@code userClientRolesRemoveDelegate}, {@code userExecuteActionsEmailDelegate}, {@code userLogoutDelegate}. Active unless {@code enabled=false};
 * a missing or invalid configuration stops the application at startup.
 */
@AutoConfiguration
@ConditionalOnClass(KeycloakAdminPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.keycloak-admin", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(KeycloakAdminProperties.class)
public class KeycloakAdminAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public KeycloakAdminRegistry keycloakAdminRegistry(KeycloakAdminProperties properties) {
        return new KeycloakAdminRegistry(
                properties.getConnections(), properties.getDefaultConnection(), properties.getStringVariableLimit());
    }

    @Bean
    @ConditionalOnMissingBean
    public KeycloakAdminPlugin keycloakAdminPlugin(KeycloakAdminRegistry registry) {
        return new KeycloakAdminPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserCreateDelegate userCreateDelegate(KeycloakAdminRegistry registry) {
        return new UserCreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserUpdateDelegate userUpdateDelegate(KeycloakAdminRegistry registry) {
        return new UserUpdateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserDisableDelegate userDisableDelegate(KeycloakAdminRegistry registry) {
        return new UserDisableDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserDeleteDelegate userDeleteDelegate(KeycloakAdminRegistry registry) {
        return new UserDeleteDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserFindDelegate userFindDelegate(KeycloakAdminRegistry registry) {
        return new UserFindDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserGroupsAddDelegate userGroupsAddDelegate(KeycloakAdminRegistry registry) {
        return new UserGroupsAddDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserGroupsRemoveDelegate userGroupsRemoveDelegate(KeycloakAdminRegistry registry) {
        return new UserGroupsRemoveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserRealmRolesAddDelegate userRealmRolesAddDelegate(KeycloakAdminRegistry registry) {
        return new UserRealmRolesAddDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserRealmRolesRemoveDelegate userRealmRolesRemoveDelegate(KeycloakAdminRegistry registry) {
        return new UserRealmRolesRemoveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserClientRolesAddDelegate userClientRolesAddDelegate(KeycloakAdminRegistry registry) {
        return new UserClientRolesAddDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserClientRolesRemoveDelegate userClientRolesRemoveDelegate(KeycloakAdminRegistry registry) {
        return new UserClientRolesRemoveDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserExecuteActionsEmailDelegate userExecuteActionsEmailDelegate(KeycloakAdminRegistry registry) {
        return new UserExecuteActionsEmailDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public UserLogoutDelegate userLogoutDelegate(KeycloakAdminRegistry registry) {
        return new UserLogoutDelegate(registry);
    }
}
