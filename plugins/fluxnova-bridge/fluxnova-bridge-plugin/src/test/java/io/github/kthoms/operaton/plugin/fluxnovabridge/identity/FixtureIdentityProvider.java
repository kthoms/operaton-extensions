/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.identity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.finos.fluxnova.bpm.engine.identity.Group;
import org.finos.fluxnova.bpm.engine.identity.GroupQuery;
import org.finos.fluxnova.bpm.engine.identity.NativeUserQuery;
import org.finos.fluxnova.bpm.engine.identity.Tenant;
import org.finos.fluxnova.bpm.engine.identity.TenantQuery;
import org.finos.fluxnova.bpm.engine.identity.User;
import org.finos.fluxnova.bpm.engine.identity.UserQuery;
import org.finos.fluxnova.bpm.engine.impl.GroupQueryImpl;
import org.finos.fluxnova.bpm.engine.impl.GroupQueryProperty;
import org.finos.fluxnova.bpm.engine.impl.Page;
import org.finos.fluxnova.bpm.engine.impl.QueryOrderingProperty;
import org.finos.fluxnova.bpm.engine.impl.TenantQueryImpl;
import org.finos.fluxnova.bpm.engine.impl.UserQueryImpl;
import org.finos.fluxnova.bpm.engine.impl.UserQueryProperty;
import org.finos.fluxnova.bpm.engine.impl.context.Context;
import org.finos.fluxnova.bpm.engine.impl.identity.IdentityProviderException;
import org.finos.fluxnova.bpm.engine.impl.identity.ReadOnlyIdentityProvider;
import org.finos.fluxnova.bpm.engine.impl.interceptor.CommandContext;
import org.finos.fluxnova.bpm.engine.impl.interceptor.CommandExecutor;
import org.finos.fluxnova.bpm.engine.impl.interceptor.Session;
import org.finos.fluxnova.bpm.engine.impl.interceptor.SessionFactory;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.GroupEntity;
import org.finos.fluxnova.bpm.engine.impl.persistence.entity.UserEntity;

/**
 * A Fluxnova 7 read-only identity provider over a fixed directory, written the way fluxnova-keycloak writes its own:
 * queries extend Fluxnova 7's query bases, {@code executeList} reads its provider from the command context, paging and
 * ordering come from the query, lookups run a query in the current command, entities are {@code new UserEntity()}.
 * User {@code boom} makes every user query fail with an {@link IdentityProviderException}.
 */
public final class FixtureIdentityProvider implements ReadOnlyIdentityProvider {

    /** id → first name, last name, groups. */
    static final Map<String, String[]> USERS = Map.of(
            "ada", new String[] {"Ada", "Lovelace", "operators"},
            "grace", new String[] {"Grace", "Hopper", "operators,admins"},
            "alan", new String[] {"Alan", "Turing", "admins"});

    static final Map<String, String> GROUPS = Map.of("operators", "Operators", "admins", "Administrators");

    /** What the last user query run saw: its criteria, paging, orderings and whether it had an executor. */
    static volatile String lastUserQuery;

    @Override
    public User findUserById(String userId) {
        return createUserQuery(Context.getCommandContext()).userId(userId).singleResult();
    }

    @Override
    public UserQuery createUserQuery() {
        return new FixtureUserQuery(Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
    }

    @Override
    public UserQuery createUserQuery(CommandContext commandContext) {
        return new FixtureUserQuery();
    }

    @Override
    public NativeUserQuery createNativeUserQuery() {
        throw new UnsupportedOperationException("fixture: native user queries");
    }

    @Override
    public boolean checkPassword(String userId, String password) {
        return USERS.containsKey(userId) && (userId + "-secret").equals(password);
    }

    @Override
    public Group findGroupById(String groupId) {
        return createGroupQuery(Context.getCommandContext()).groupId(groupId).singleResult();
    }

    @Override
    public GroupQuery createGroupQuery() {
        return new FixtureGroupQuery(Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
    }

    @Override
    public GroupQuery createGroupQuery(CommandContext commandContext) {
        return new FixtureGroupQuery();
    }

    @Override
    public Tenant findTenantById(String tenantId) {
        return null;
    }

    @Override
    public TenantQuery createTenantQuery() {
        return new FixtureTenantQuery(Context.getProcessEngineConfiguration().getCommandExecutorTxRequired());
    }

    @Override
    public TenantQuery createTenantQuery(CommandContext commandContext) {
        return new FixtureTenantQuery();
    }

    @Override
    public void flush() {
        // a read-only directory has nothing to flush
    }

    @Override
    public void close() {
        // nothing held open
    }

    /** The factory a Fluxnova 7 plugin installs. */
    public static final class Factory implements SessionFactory {
        @Override
        public Class<?> getSessionType() {
            return ReadOnlyIdentityProvider.class;
        }

        @Override
        public Session openSession() {
            return new FixtureIdentityProvider();
        }
    }

    private static <T> List<T> page(List<T> all, Page page, int firstResult, int maxResults) {
        int first = page != null ? page.getFirstResult() : firstResult;
        int max = page != null ? page.getMaxResults() : maxResults;
        return all.stream().skip(first).limit(max).toList();
    }

    private static <T> Comparator<T> ordering(
            List<QueryOrderingProperty> orderings, Map<Object, Function<T, String>> keys) {
        Comparator<T> comparator = (a, b) -> 0;
        for (QueryOrderingProperty ordering : orderings) {
            Function<T, String> key = keys.get(ordering.getQueryProperty());
            if (key == null) {
                throw new IllegalArgumentException("fixture: no ordering by " + ordering.getQueryProperty());
            }
            Comparator<T> next = Comparator.comparing(key);
            comparator = comparator.thenComparing(
                    "desc".equals(ordering.getDirection().getName()) ? next.reversed() : next);
        }
        return comparator;
    }

    static final class FixtureUserQuery extends UserQueryImpl {
        private final boolean withExecutor;

        FixtureUserQuery() {
            withExecutor = false;
        }

        FixtureUserQuery(CommandExecutor executor) {
            super(executor);
            withExecutor = true;
        }

        @Override
        public UserQuery memberOfTenant(String tenantId) {
            throw new UnsupportedOperationException("fixture: tenants are not supported");
        }

        @Override
        public long executeCount(CommandContext commandContext) {
            return find(commandContext).size();
        }

        @Override
        public List<User> executeList(CommandContext commandContext, Page page) {
            return page(find(commandContext), page, getFirstResult(), getMaxResults());
        }

        private List<User> find(CommandContext commandContext) {
            if (!(commandContext.getReadOnlyIdentityProvider() instanceof FixtureIdentityProvider)) {
                throw new IllegalStateException(
                        "fixture: not my provider " + commandContext.getReadOnlyIdentityProvider());
            }
            lastUserQuery = "id=" + getId() + " ids=" + Arrays.toString(getIds()) + " firstNameLike="
                    + getFirstNameLike() + " lastName=" + getLastName() + " groupId=" + getGroupId() + " first="
                    + getFirstResult() + " max=" + getMaxResults() + " orderings="
                    + getOrderingProperties().size()
                    + " executor=" + withExecutor;
            if ("boom".equals(getId())) {
                throw new IdentityProviderException("Unable to query users", new IllegalStateException("down"));
            }
            List<User> users = new ArrayList<>();
            for (Map.Entry<String, String[]> entry : USERS.entrySet()) {
                String userId = entry.getKey();
                String[] data = entry.getValue();
                if ((getId() == null || getId().equals(userId))
                        && (getIds() == null || Arrays.asList(getIds()).contains(userId))
                        && (getFirstNameLike() == null
                                || data[0].toLowerCase()
                                        .matches(getFirstNameLike()
                                                .replace("%", ".*")
                                                .toLowerCase()))
                        && (getLastName() == null || getLastName().equals(data[1]))
                        && (getGroupId() == null
                                || Arrays.asList(data[2].split(",")).contains(getGroupId()))) {
                    UserEntity user = new UserEntity();
                    user.setId(userId);
                    user.setFirstName(data[0]);
                    user.setLastName(data[1]);
                    user.setEmail(userId + "@example.org");
                    users.add(user);
                }
            }
            users.sort(Comparator.comparing(User::getId));
            users.sort(ordering(
                    getOrderingProperties(),
                    Map.of(
                            UserQueryProperty.USER_ID, User::getId,
                            UserQueryProperty.FIRST_NAME, User::getFirstName,
                            UserQueryProperty.LAST_NAME, User::getLastName,
                            UserQueryProperty.EMAIL, User::getEmail)));
            return users;
        }
    }

    static final class FixtureGroupQuery extends GroupQueryImpl {
        FixtureGroupQuery() {}

        FixtureGroupQuery(CommandExecutor executor) {
            super(executor);
        }

        @Override
        public long executeCount(CommandContext commandContext) {
            return find().size();
        }

        @Override
        public List<Group> executeList(CommandContext commandContext, Page page) {
            return page(find(), page, getFirstResult(), getMaxResults());
        }

        private List<Group> find() {
            List<Group> groups = new ArrayList<>();
            for (Map.Entry<String, String> entry : GROUPS.entrySet()) {
                boolean member = getUserId() == null
                        || (USERS.containsKey(getUserId())
                                && Arrays.asList(USERS.get(getUserId())[2].split(","))
                                        .contains(entry.getKey()));
                if ((getId() == null || getId().equals(entry.getKey())) && member) {
                    GroupEntity group = new GroupEntity();
                    group.setId(entry.getKey());
                    group.setName(entry.getValue());
                    group.setType("WORKFLOW");
                    groups.add(group);
                }
            }
            groups.sort(Comparator.comparing(Group::getId));
            groups.sort(ordering(
                    getOrderingProperties(),
                    Map.of(GroupQueryProperty.GROUP_ID, Group::getId, GroupQueryProperty.NAME, Group::getName)));
            return groups;
        }
    }

    static final class FixtureTenantQuery extends TenantQueryImpl {
        FixtureTenantQuery() {}

        FixtureTenantQuery(CommandExecutor executor) {
            super(executor);
        }

        @Override
        public long executeCount(CommandContext commandContext) {
            return 0;
        }

        @Override
        public List<Tenant> executeList(CommandContext commandContext, Page page) {
            return new ArrayList<>();
        }
    }
}
