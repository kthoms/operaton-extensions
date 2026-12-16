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

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cmd.StartProcessInstanceAtActivitiesCmd;
import org.operaton.bpm.engine.impl.cmd.StartProcessInstanceCmd;
import org.operaton.bpm.engine.impl.cmd.SubmitStartFormCmd;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A command interceptor before the engine's transaction interceptors ({@code customPreCommandInterceptorsTxRequired}),
 * so it sees a command after its transaction has been rolled back. For a command called from outside any engine
 * command it
 *
 * <ul>
 *   <li>unwraps a {@link DuplicateProcessInstanceException} from the engine's own exceptions wrapped around it, so
 *       that the caller receives that type (an exception of application code that wraps it is left alone);
 *   <li>for a start command of a definition in {@link DuplicateStartMode#RETURN_EXISTING} mode, looks the holder of
 *       the key up in a new command and returns it as {@link ExistingProcessInstance}. When the holder ended in the
 *       meantime (outside the window) the start is run again, at most {@value #MAX_ATTEMPTS} times; when the caller
 *       may not read the holder, the duplicate exception is thrown;
 *   <li>removes the id of the existing instance from the exception when the authenticated caller may not read that
 *       instance.
 * </ul>
 *
 * Inside a running command (a delegate or listener that starts a process, a call activity) it does nothing: that
 * command's transaction has failed with the start and cannot continue. Immutable and thread-safe.
 */
final class DuplicateStartInterceptor extends CommandInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(DuplicateStartInterceptor.class);

    static final int MAX_ATTEMPTS = 3;

    private final StartRules rules;
    private final GuardRepository repository;
    private final ProcessEngineConfigurationImpl configuration;

    /** How often a duplicate that the database detected (no existing id) was answered with the holder; for tests. */
    private final AtomicLong resolvedAfterRace = new AtomicLong();

    DuplicateStartInterceptor(
            StartRules rules, GuardRepository repository, ProcessEngineConfigurationImpl configuration) {
        this.rules = rules;
        this.repository = repository;
        this.configuration = configuration;
    }

    long resolvedAfterRace() {
        return resolvedAfterRace.get();
    }

    @Override
    public <T> T execute(Command<T> command) {
        if (EngineAccess.insideCommand()) {
            return next.execute(command);
        }
        for (int attempt = 1; ; attempt++) {
            try {
                return next.execute(command);
            } catch (RuntimeException e) {
                Optional<DuplicateProcessInstanceException> found = duplicateIn(e);
                if (found.isEmpty()) {
                    throw e;
                }
                DuplicateProcessInstanceException duplicate = found.get();
                // a duplicate of another engine's rules (not ours) is passed on as it is
                Optional<StartRule> matched = rules.match(duplicate.getProcessDefinitionKey());
                if (matched.isEmpty()
                        || matched.get().mode() != DuplicateStartMode.RETURN_EXISTING
                        || !returnsAnInstance(command)
                        || duplicate.refusedBy() != command) {
                    throw visibleToCaller(duplicate);
                }
                StartRule rule = matched.get();
                GuardKey key = new GuardKey(
                        duplicate.getProcessDefinitionKey(), duplicate.getBusinessKey(), duplicate.getTenantId());
                LookupExistingCmd.Result result = next.execute(new LookupExistingCmd(key, rule, repository));
                if (result instanceof LookupExistingCmd.Found existing) {
                    LOG.debug(
                            "Returned the existing process instance {} for {}",
                            existing.instance().getId(),
                            key);
                    if (duplicate.getExistingProcessInstanceId() == null) {
                        resolvedAfterRace.incrementAndGet();
                    }
                    return asResult(existing.instance());
                }
                if (result instanceof LookupExistingCmd.NotVisible notVisible) {
                    LOG.debug(
                            "The existing process instance {} of {} is not visible to the caller",
                            notVisible.processInstanceId(),
                            key);
                    throw visibleToCaller(duplicate);
                }
                if (attempt >= MAX_ATTEMPTS) {
                    throw visibleToCaller(duplicate);
                }
                LOG.debug("The holder of {} ended before it could be returned: starting again", key);
            }
        }
    }

    /**
     * The duplicate as the caller may see it: with an authenticated user who may not read the existing instance
     * (authorizations or tenant check), its id is removed.
     */
    private DuplicateProcessInstanceException visibleToCaller(DuplicateProcessInstanceException duplicate) {
        String existingId = duplicate.getExistingProcessInstanceId();
        if (existingId == null || configuration.getIdentityService().getCurrentAuthentication() == null) {
            return duplicate;
        }
        Boolean readable = next.execute(new ReadableCmd(existingId));
        return Boolean.TRUE.equals(readable) ? duplicate : duplicate.withoutExistingInstance();
    }

    @SuppressWarnings("unchecked")
    private static <T> T asResult(ExistingProcessInstance instance) {
        // the start commands return ProcessInstanceWithVariables or ProcessInstance; ExistingProcessInstance is both
        return (T) instance;
    }

    private static boolean returnsAnInstance(Command<?> command) {
        return command instanceof StartProcessInstanceCmd
                || command instanceof StartProcessInstanceAtActivitiesCmd
                || command instanceof SubmitStartFormCmd;
    }

    /**
     * The duplicate exception in the failure, when only the engine's own exceptions ({@link ProcessEngineException})
     * are wrapped around it; a failure that application code wrapped into its own type is left as it is.
     */
    private static Optional<DuplicateProcessInstanceException> duplicateIn(Throwable failure) {
        // bounded: a cause chain with a cycle must not loop forever
        Throwable t = failure;
        for (int depth = 0; t instanceof ProcessEngineException && depth < 64; depth++, t = t.getCause()) {
            if (t instanceof DuplicateProcessInstanceException duplicate) {
                return Optional.of(duplicate);
            }
        }
        return Optional.empty();
    }
}
