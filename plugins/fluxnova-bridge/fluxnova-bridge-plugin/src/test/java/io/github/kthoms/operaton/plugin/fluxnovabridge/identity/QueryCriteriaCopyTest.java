/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import io.github.kthoms.operaton.plugin.fluxnovabridge.internal.BridgeGroupQuery;
import io.github.kthoms.operaton.plugin.fluxnovabridge.internal.BridgeTenantQuery;
import io.github.kthoms.operaton.plugin.fluxnovabridge.internal.BridgeUserQuery;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.finos.fluxnova.bpm.engine.identity.Group;
import org.finos.fluxnova.bpm.engine.identity.GroupQuery;
import org.finos.fluxnova.bpm.engine.identity.NativeUserQuery;
import org.finos.fluxnova.bpm.engine.identity.Tenant;
import org.finos.fluxnova.bpm.engine.identity.TenantQuery;
import org.finos.fluxnova.bpm.engine.identity.User;
import org.finos.fluxnova.bpm.engine.identity.UserQuery;
import org.finos.fluxnova.bpm.engine.impl.AbstractQuery;
import org.finos.fluxnova.bpm.engine.impl.GroupQueryImpl;
import org.finos.fluxnova.bpm.engine.impl.Page;
import org.finos.fluxnova.bpm.engine.impl.TenantQueryImpl;
import org.finos.fluxnova.bpm.engine.impl.UserQueryImpl;
import org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.finos.fluxnova.bpm.engine.impl.interceptor.CommandContext;
import org.finos.fluxnova.bpm.engine.impl.interceptor.Session;
import org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.interceptor.CommandExecutor;

/**
 * Every criterion of Operaton's user, group and tenant query reaches the Fluxnova 7 provider's query. The criteria are
 * the declared instance fields of Operaton's {@code UserQueryImpl}, {@code GroupQueryImpl} and {@code TenantQueryImpl}
 * as loaded at run time, so a criterion a later Operaton minor adds fails here until the bridge copies it: each field
 * is set alone to a distinct value, the query runs through the bridge, and the Fluxnova 7 query must hold that value
 * in its field of the same name (Fluxnova 7 and Operaton share the query implementations' lineage). A field that is
 * not a criterion is listed in {@link #NOT_CRITERIA} with its reason.
 */
class QueryCriteriaCopyTest {

    /** Declared fields of the Operaton query classes that are not criteria, each with the reason. */
    private static final Map<String, String> NOT_CRITERIA = Map.of();

    private static ProcessEngine engine;
    private static CommandExecutor executor;

    /** The Fluxnova 7 query the last bridge run handed to the capturing provider. */
    private static AbstractQuery<?, ?> captured;

    @BeforeAll
    static void startEngine() {
        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(new org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin() {
            @Override
            public void preInit(org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl foreign) {
                foreign.setIdentityProviderSessionFactory(new SessionFactory() {
                    @Override
                    public Class<?> getSessionType() {
                        return ReadOnlyIdentityProvider.class;
                    }

                    @Override
                    public Session openSession() {
                        return new CapturingProvider();
                    }
                });
            }
        }));
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName("identity-criteria");
        cfg.setJdbcUrl("jdbc:h2:mem:identity-criteria;DB_CLOSE_DELAY=1000");
        cfg.setJobExecutorActivate(false);
        cfg.setProcessEnginePlugins(List.of(bridge));
        engine = cfg.buildProcessEngine();
        executor = ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .getCommandExecutorTxRequired();
    }

    @AfterAll
    static void closeEngine() {
        engine.close();
    }

    static Stream<Arguments> criteria() {
        List<Arguments> rows = new ArrayList<>();
        addRows(rows, org.operaton.bpm.engine.impl.UserQueryImpl.class, () -> new BridgeUserQuery(executor));
        addRows(rows, org.operaton.bpm.engine.impl.GroupQueryImpl.class, () -> new BridgeGroupQuery(executor));
        addRows(rows, org.operaton.bpm.engine.impl.TenantQueryImpl.class, () -> new BridgeTenantQuery(executor));
        return rows.stream();
    }

    private static void addRows(
            List<Arguments> rows,
            Class<?> operatonType,
            Supplier<org.operaton.bpm.engine.impl.AbstractQuery<?, ?>> query) {
        for (Field field : operatonType.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && !NOT_CRITERIA.containsKey(field.getName())) {
                rows.add(Arguments.of(operatonType.getSimpleName() + "." + field.getName(), field, query));
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("criteria")
    void theCriterionReachesTheFluxnovaQuery(
            String name, Field field, Supplier<org.operaton.bpm.engine.impl.AbstractQuery<?, ?>> newQuery)
            throws ReflectiveAccessException {
        org.operaton.bpm.engine.impl.AbstractQuery<?, ?> query = newQuery.get();
        Object value = distinctValue(field);
        set(field, query, value);
        captured = null;

        query.list();

        assertThat(captured).as("the Fluxnova 7 query that ran").isNotNull();
        Field foreignField = foreignField(captured.getClass(), field.getName());
        if (foreignField == null) {
            fail(
                    "%s has no Fluxnova 7 counterpart: map it in the bridge query or list it in NOT_CRITERIA with a reason",
                    name);
        }
        assertThat(get(foreignField, captured))
                .as("%s on the Fluxnova 7 query", name)
                .isEqualTo(value);
    }

    private static Object distinctValue(Field field) {
        Class<?> type = field.getType();
        if (type == String.class) {
            return "value-of-" + field.getName();
        }
        if (type == String[].class) {
            return new String[] {"value-of-" + field.getName()};
        }
        if (type == boolean.class || type == Boolean.class) {
            return Boolean.TRUE;
        }
        throw new IllegalStateException("criterion " + field + " has a type this test cannot set yet: " + type);
    }

    private static Field foreignField(Class<?> type, String name) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (field.getName().equals(name) && !Modifier.isStatic(field.getModifiers())) {
                    return field;
                }
            }
        }
        return null;
    }

    private static void set(Field field, Object target, Object value) throws ReflectiveAccessException {
        try {
            field.setAccessible(true);
            field.set(target, value);
        } catch (IllegalAccessException e) {
            throw new ReflectiveAccessException(field, e);
        }
    }

    private static Object get(Field field, Object target) throws ReflectiveAccessException {
        try {
            field.setAccessible(true);
            return field.get(target);
        } catch (IllegalAccessException e) {
            throw new ReflectiveAccessException(field, e);
        }
    }

    /** A reflective read or write the test could not make. */
    static final class ReflectiveAccessException extends Exception {
        ReflectiveAccessException(Field field, IllegalAccessException cause) {
            super("cannot access " + field, cause);
        }
    }

    /** A provider whose queries record themselves and find nothing. */
    static final class CapturingProvider implements ReadOnlyIdentityProvider {
        @Override
        public UserQuery createUserQuery(CommandContext commandContext) {
            return new UserQueryImpl() {
                @Override
                public long executeCount(CommandContext cc) {
                    captured = this;
                    return 0;
                }

                @Override
                public List<User> executeList(CommandContext cc, Page page) {
                    captured = this;
                    return new ArrayList<>();
                }
            };
        }

        @Override
        public GroupQuery createGroupQuery(CommandContext commandContext) {
            return new GroupQueryImpl() {
                @Override
                public long executeCount(CommandContext cc) {
                    captured = this;
                    return 0;
                }

                @Override
                public List<Group> executeList(CommandContext cc, Page page) {
                    captured = this;
                    return new ArrayList<>();
                }
            };
        }

        @Override
        public TenantQuery createTenantQuery(CommandContext commandContext) {
            return new TenantQueryImpl() {
                @Override
                public long executeCount(CommandContext cc) {
                    captured = this;
                    return 0;
                }

                @Override
                public List<Tenant> executeList(CommandContext cc, Page page) {
                    captured = this;
                    return new ArrayList<>();
                }
            };
        }

        @Override
        public UserQuery createUserQuery() {
            throw new AssertionError("the bridge uses createUserQuery(CommandContext)");
        }

        @Override
        public GroupQuery createGroupQuery() {
            throw new AssertionError("the bridge uses createGroupQuery(CommandContext)");
        }

        @Override
        public TenantQuery createTenantQuery() {
            throw new AssertionError("the bridge uses createTenantQuery(CommandContext)");
        }

        @Override
        public NativeUserQuery createNativeUserQuery() {
            throw new AssertionError("not used");
        }

        @Override
        public boolean checkPassword(String userId, String password) {
            throw new AssertionError("not used");
        }

        @Override
        public User findUserById(String userId) {
            throw new AssertionError("not used");
        }

        @Override
        public Group findGroupById(String groupId) {
            throw new AssertionError("not used");
        }

        @Override
        public Tenant findTenantById(String tenantId) {
            throw new AssertionError("not used");
        }

        @Override
        public void flush() {
            // nothing to flush
        }

        @Override
        public void close() {
            // nothing held
        }
    }
}
