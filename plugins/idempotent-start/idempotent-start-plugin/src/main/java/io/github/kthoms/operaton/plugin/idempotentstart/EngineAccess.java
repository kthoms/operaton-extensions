/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.idempotentstart;

import java.sql.Connection;
import java.util.Date;
import java.util.Objects;
import java.util.Optional;
import org.apache.ibatis.session.SqlSession;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/**
 * Every use of the engine's {@code impl} packages that is not a documented extension point (the plugin, parse
 * listener, session factory and command interceptor SPIs) in one place, so that a minor that changes one of
 * them has one class to fix. Stateless.
 *
 * <ul>
 *   <li>{@link Context#getCommandContext()} returns {@code null} without a command in Operaton 2.0 and 2.1 and
 *       throws in 2.2; {@link Context#getCommandInvocationContext()} returns {@code null} in all three and is
 *       what {@link #insideCommand()} uses.
 *   <li>The connection of the command is {@code DbSqlSession.getSqlSession().getConnection()}.
 *   <li>An instance is running when the command's {@code ExecutionManager} finds its execution and it has not
 *       ended; it reads the entity cache first, so an instance started earlier in the same command counts. Its
 *       definition key comes from {@code ExecutionEntity.getProcessDefinition()}, which a migration changes.
 * </ul>
 */
final class EngineAccess {

    private EngineAccess() {}

    /** True when the current thread runs inside an engine command (of any engine). */
    static boolean insideCommand() {
        return Context.getCommandInvocationContext() != null;
    }

    /** The command of the innermost running command invocation; fails when there is none. */
    static Object currentCommand() {
        if (!insideCommand()) {
            throw new IllegalStateException("the idempotent start plugin needs a running engine command");
        }
        return Context.getCommandInvocationContext().getCommand();
    }

    /** The command context of the running command; fails when there is none. */
    static CommandContext commandContext() {
        if (!insideCommand()) {
            throw new IllegalStateException("the idempotent start plugin needs a running engine command");
        }
        return Context.getCommandContext();
    }

    /**
     * The connection of the running command. The plugin writes with plain JDBC on it, which MyBatis does not count
     * as a change of its session; {@link GuardTxSession} (one per command) makes a standalone engine commit and roll
     * back the session with the command.
     */
    static Connection connection(CommandContext commandContext) {
        SqlSession session = commandContext.getDbSqlSession().getSqlSession();
        commandContext.getSession(GuardTxSession.class).register(commandContext, session);
        return session.getConnection();
    }

    /** Definition key, business key and tenant of a running process instance. */
    record RunningInstance(String processDefinitionKey, String businessKey, String tenantId) {}

    /**
     * The process instance with this id as this command sees it (the entity cache first), when it exists and has not
     * ended.
     */
    static Optional<RunningInstance> runningInstance(CommandContext commandContext, String processInstanceId) {
        ExecutionEntity instance = commandContext.getExecutionManager().findExecutionById(processInstanceId);
        if (instance == null || instance.isEnded()) {
            return Optional.empty();
        }
        return Optional.of(new RunningInstance(
                instance.getProcessDefinition().getKey(), instance.getBusinessKey(), instance.getTenantId()));
    }

    /**
     * True when the process instance still runs and still has exactly this definition key, business key and tenant:
     * a guard row whose instance was migrated to another definition or changed its business key does not hold the
     * key any more.
     */
    static boolean holds(CommandContext commandContext, String processInstanceId, GuardKey key) {
        return runningInstance(commandContext, processInstanceId)
                .filter(i -> key.processDefinitionKey().equals(i.processDefinitionKey())
                        && key.businessKey().equals(i.businessKey())
                        && Objects.equals(key.tenantId(), i.tenantId()))
                .isPresent();
    }

    /** The engine's clock, which tests may set. */
    static Date now() {
        return ClockUtil.getCurrentTime();
    }
}
