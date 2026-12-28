/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.List;
import org.finos.fluxnova.bpm.engine.impl.context.Context;
import org.finos.fluxnova.bpm.engine.impl.identity.WritableIdentityProvider;
import org.finos.fluxnova.bpm.engine.impl.interceptor.CommandExecutor;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.identity.IdentityProviderException;

/**
 * A Fluxnova 7 identity provider on Operaton, on a real engine: every query path (Operaton's identity service, the
 * {@code createUserQuery(CommandContext)} overload inside a command, the Fluxnova 7 identity service, a Fluxnova 7 query
 * run directly on its executor or in the current command), the copied criteria, paging and orderings, the lookups,
 * the command context members, the authorization entities and the exception mapping.
 */
class IdentityProviderBridgeTest {

    private static ProcessEngine engine;
    private static IdentityService identityService;
    private static ProcessEngineConfigurationImpl configuration;

    @BeforeAll
    static void startEngine() {
        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(new org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin() {
            @Override
            public void preInit(org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign) {
                foreign.setIdentityProviderSessionFactory(new FixtureIdentityProvider.Factory());
            }
        }));
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName("identity-bridge");
        cfg.setJdbcUrl("jdbc:h2:mem:identity-bridge;DB_CLOSE_DELAY=1000");
        cfg.setJobExecutorActivate(false);
        cfg.setAuthorizationEnabled(true);
        cfg.setProcessEnginePlugins(List.of(bridge));
        engine = cfg.buildProcessEngine();
        identityService = engine.getIdentityService();
        configuration = cfg;
    }

    @AfterAll
    static void closeEngine() {
        engine.close();
    }

    private static List<String> ids(List<User> users) {
        return users.stream().map(User::getId).toList();
    }

    @Test
    void operatonQueriesRunAsTheProvidersQueriesWithEveryCriterionPagingAndOrdering() {
        assertThat(ids(identityService
                        .createUserQuery()
                        .orderByUserLastName()
                        .asc()
                        .list()))
                .containsExactly("grace", "ada", "alan");
        assertThat(ids(identityService
                        .createUserQuery()
                        .orderByUserFirstName()
                        .desc()
                        .list()))
                .containsExactly("grace", "alan", "ada");
        assertThat(ids(identityService
                        .createUserQuery()
                        .orderByUserLastName()
                        .asc()
                        .listPage(1, 1)))
                .containsExactly("ada");
        assertThat(FixtureIdentityProvider.lastUserQuery).contains("first=1 max=1 orderings=1 executor=false");

        assertThat(ids(identityService
                        .createUserQuery()
                        .userFirstNameLike("%a%")
                        .memberOfGroup("admins")
                        .list()))
                .containsExactly("alan", "grace");
        assertThat(FixtureIdentityProvider.lastUserQuery)
                .contains("firstNameLike=%a%")
                .contains("groupId=admins");
        assertThat(ids(identityService.createUserQuery().userIdIn("ada", "alan").list()))
                .containsExactly("ada", "alan");
        assertThat(identityService.createUserQuery().userLastName("Hopper").count())
                .isEqualTo(1);
        User ada = identityService.createUserQuery().userId("ada").singleResult();
        assertThat(ada.getFirstName()).isEqualTo("Ada");
        assertThat(ada.getEmail()).isEqualTo("ada@example.org");
        assertThat(ada).isInstanceOf(org.operaton.bpm.engine.impl.persistence.entity.UserEntity.class);
        assertThatThrownBy(() -> identityService
                        .createUserQuery()
                        .memberOfGroup("operators")
                        .singleResult())
                .isInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .hasMessageContaining("instead of max 1");

        assertThat(identityService
                        .createGroupQuery()
                        .groupMember("grace")
                        .orderByGroupId()
                        .asc()
                        .list())
                .extracting(Group::getId)
                .containsExactly("admins", "operators");
        assertThat(identityService
                        .createGroupQuery()
                        .groupId("admins")
                        .singleResult()
                        .getName())
                .isEqualTo("Administrators");
        assertThat(identityService.createTenantQuery().count()).isZero();
    }

    @Test
    void theCommandContextOverloadRunsInTheCommand() {
        List<String> found = configuration
                .getCommandExecutorTxRequired()
                .execute(commandContext -> ids(commandContext
                        .getReadOnlyIdentityProvider()
                        .createUserQuery(commandContext)
                        .memberOfGroup("operators")
                        .list()));
        assertThat(found).containsExactly("ada", "grace");
    }

    @Test
    void lookupsAndPasswordsGoToTheProvider() {
        assertThat(identityService.checkPassword("ada", "ada-secret")).isTrue();
        assertThat(identityService.checkPassword("ada", "wrong")).isFalse();
        User grace = configuration
                .getCommandExecutorTxRequired()
                .execute(commandContext ->
                        commandContext.getReadOnlyIdentityProvider().findUserById("grace"));
        assertThat(grace.getLastName()).isEqualTo("Hopper");
        Group admins = configuration
                .getCommandExecutorTxRequired()
                .execute(commandContext ->
                        commandContext.getReadOnlyIdentityProvider().findGroupById("admins"));
        assertThat(admins.getType()).isEqualTo("WORKFLOW");
        assertThat(identityService.createUserQuery().userId("nobody").singleResult())
                .isNull();
    }

    @Test
    void theFluxnovaApiRunsTheSameQueries() {
        org.finos.fluxnova.bpm.engine.ProcessEngine foreign =
                Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);
        assertThat(foreign.getIdentityService()
                        .createUserQuery()
                        .orderByUserLastName()
                        .desc()
                        .listPage(0, 1)
                        .get(0)
                        .getId())
                .isEqualTo("alan");
        assertThat(foreign.getIdentityService()
                        .createGroupQuery()
                        .groupMember("ada")
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aFluxnovaQueryRunsOnItsExecutorOrInTheCurrentCommand() {
        assertThat(Context.getCommandContext()).as("outside a command").isNull();
        CommandExecutor executor = org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.of(
                        configuration)
                .getCommandExecutorTxRequired();

        FixtureIdentityProvider.FixtureUserQuery onExecutor = new FixtureIdentityProvider.FixtureUserQuery(executor);
        assertThat(onExecutor.userId("ada").singleResult().getLastName()).isEqualTo("Lovelace");
        assertThat(FixtureIdentityProvider.lastUserQuery).contains("executor=true");
        assertThat(new FixtureIdentityProvider.FixtureUserQuery(executor).count())
                .isEqualTo(3);
        assertThat(new FixtureIdentityProvider.FixtureUserQuery(executor)
                        .orderByUserId()
                        .desc()
                        .listPage(0, 2))
                .extracting(org.finos.fluxnova.bpm.engine.identity.User::getId)
                .containsExactly("grace", "alan");
        assertThatThrownBy(() -> new FixtureIdentityProvider.FixtureUserQuery(executor)
                        .orderByUserId()
                        .list())
                .isInstanceOf(org.finos.fluxnova.bpm.engine.exception.NotValidException.class)
                .hasMessageContaining("call asc() or desc()");

        identityService.setAuthenticatedUserId("ada");
        try {
            String inCommand = executor.execute(commandContext -> {
                assertThat(Context.getCommandContext()).isEqualTo(commandContext);
                assertThat(commandContext.getReadOnlyIdentityProvider()).isInstanceOf(FixtureIdentityProvider.class);
                assertThat(commandContext
                                .getAuthorizationManager()
                                .isAuthorized(
                                        org.finos.fluxnova.bpm.engine.authorization.Permissions.READ,
                                        org.finos.fluxnova.bpm.engine.authorization.Resources.USER,
                                        "ada"))
                        .as("ada has no authorization")
                        .isFalse();
                return commandContext.getAuthenticatedUserId() + ":"
                        + new FixtureIdentityProvider.FixtureUserQuery()
                                .userId("grace")
                                .singleResult()
                                .getFirstName();
            });
            assertThat(inCommand).isEqualTo("ada:Grace");
        } finally {
            identityService.clearAuthentication();
        }
    }

    @Test
    void anAuthorizationEntityBuiltOnTheFluxnovaSideIsSavedAndChecked() {
        org.finos.fluxnova.bpm.engine.ProcessEngine foreign =
                Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);
        org.finos.fluxnova.bpm.engine.impl.persistence.entity.AuthorizationEntity grant =
                new org.finos.fluxnova.bpm.engine.impl.persistence.entity.AuthorizationEntity(
                        Authorization.AUTH_TYPE_GRANT);
        grant.setGroupId("operators");
        grant.setResource(org.finos.fluxnova.bpm.engine.authorization.Resources.PROCESS_DEFINITION);
        grant.setResourceId("*");
        grant.addPermission(org.finos.fluxnova.bpm.engine.authorization.Permissions.ALL);
        assertThat(((Adapter<?>) grant).unwrap())
                .isInstanceOf(org.operaton.bpm.engine.impl.persistence.entity.AuthorizationEntity.class);
        foreign.getAuthorizationService().saveAuthorization(grant);
        try {
            assertThat(engine.getAuthorizationService()
                            .isUserAuthorized(
                                    "ada", List.of("operators"), Permissions.ALL, Resources.PROCESS_DEFINITION, "*"))
                    .isTrue();
            assertThat(grant.getId()).isNotNull();
        } finally {
            engine.getAuthorizationService().deleteAuthorization(grant.getId());
        }
    }

    @Test
    void aProviderFailureIsAnIdentityProviderExceptionOnEitherSide() {
        assertThatThrownBy(
                        () -> identityService.createUserQuery().userId("boom").list())
                .isExactlyInstanceOf(IdentityProviderException.class)
                .hasMessage("Unable to query users")
                .hasCauseExactlyInstanceOf(org.finos.fluxnova.bpm.engine.impl.identity.IdentityProviderException.class);
        org.finos.fluxnova.bpm.engine.ProcessEngine foreign =
                Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);
        assertThatThrownBy(() -> foreign.getIdentityService()
                        .createUserQuery()
                        .userId("boom")
                        .count())
                .isInstanceOf(org.finos.fluxnova.bpm.engine.impl.identity.IdentityProviderException.class)
                .hasMessage("Unable to query users");
        assertThatThrownBy(() ->
                        identityService.createUserQuery().memberOfTenant("t1").list())
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("fixture: tenants are not supported");
    }

    @Test
    void anOrderingWithRelationConditionsFailsLoudly() {
        org.operaton.bpm.engine.impl.QueryOrderingProperty ordering =
                new org.operaton.bpm.engine.impl.QueryOrderingProperty(
                        org.operaton.bpm.engine.impl.UserQueryProperty.USER_ID,
                        org.operaton.bpm.engine.impl.Direction.ASCENDING);
        ordering.setRelationConditions(
                java.util.Arrays.asList((org.operaton.bpm.engine.impl.QueryEntityRelationCondition) null));
        org.operaton.bpm.engine.identity.UserQuery query = identityService.createUserQuery();
        ((org.operaton.bpm.engine.impl.AbstractQuery<?, ?>) query).orderBy(ordering);

        assertThatThrownBy(query::list)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: QueryOrderingProperty#setRelationConditions");
    }

    @Test
    void aSessionTypeThatIsNotAnIdentityProviderFailsTheEngineBuild() {
        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(new org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin() {
            @Override
            public void preInit(org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign) {
                foreign.setIdentityProviderSessionFactory(
                        new org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory() {
                            @Override
                            public Class<?> getSessionType() {
                                return String.class;
                            }

                            @Override
                            public org.finos.fluxnova.bpm.engine.impl.interceptor.Session openSession() {
                                throw new AssertionError("never opened");
                            }
                        });
            }
        }));
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName("identity-bad-type");
        cfg.setJdbcUrl("jdbc:h2:mem:identity-bad-type;DB_CLOSE_DELAY=1000");
        cfg.setJobExecutorActivate(false);
        cfg.setProcessEnginePlugins(List.of(bridge));
        assertThatThrownBy(cfg::buildProcessEngine)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("declares the session type java.lang.String");
    }

    /** A session type that is a Fluxnova 7 writable identity provider (no instance is ever needed). */
    private interface WritableSession extends WritableIdentityProvider {}

    @Test
    void aWritableSessionTypeFailsTheEngineBuild() {
        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(new org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin() {
            @Override
            public void preInit(org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign) {
                foreign.setIdentityProviderSessionFactory(
                        new org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory() {
                            @Override
                            public Class<?> getSessionType() {
                                return WritableSession.class;
                            }

                            @Override
                            public org.finos.fluxnova.bpm.engine.impl.interceptor.Session openSession() {
                                throw new AssertionError("never opened");
                            }
                        });
            }
        }));
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName("identity-writable");
        cfg.setJdbcUrl("jdbc:h2:mem:identity-writable;DB_CLOSE_DELAY=1000");
        cfg.setJobExecutorActivate(false);
        cfg.setProcessEnginePlugins(List.of(bridge));
        assertThatThrownBy(cfg::buildProcessEngine)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: writable identity providers ("
                        + WritableSession.class.getName() + ")");
    }
}
