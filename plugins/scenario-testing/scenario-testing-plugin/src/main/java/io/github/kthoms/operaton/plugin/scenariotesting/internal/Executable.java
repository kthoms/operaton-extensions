/*
 * Copyright the camunda-platform-scenario authors (Martin Schimak, plexiti GmbH)
 * Licensed under the Apache License, Version 2.0
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-scenario (Apache-2.0),
 * adapted to Operaton and reworked (no static mutable state, no reflection).
 */
package io.github.kthoms.operaton.plugin.scenariotesting.internal;

import io.github.kthoms.operaton.plugin.scenariotesting.defer.Deferred;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.job.*;
import io.github.kthoms.operaton.plugin.scenariotesting.internal.waitstate.*;
import java.util.*;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.runtime.Job;

/**
 * @author Martin Schimak
 */
@SuppressWarnings("unchecked")
public interface Executable<S> extends Comparable<S> {

    void execute();

    class Waitstates {

        static WaitstateExecutable newInstance(ProcessRunnerImpl runner, HistoricActivityInstance instance) {
            if (runner.isExecuted(instance)) {
                return null;
            }
            switch (instance.getActivityType()) {
                case "userTask":
                    return new UserTaskExecutable(runner, instance);
                case "intermediateSignalCatch":
                    return new SignalIntermediateCatchEventExecutable(runner, instance);
                case "intermediateMessageCatch":
                    return new MessageIntermediateCatchEventExecutable(runner, instance);
                case "receiveTask":
                    return new ReceiveTaskExecutable(runner, instance);
                case "intermediateTimer":
                    return new TimerIntermediateEventExecutable(runner, instance);
                case "intermediateConditional":
                    return new ConditionalIntermediateEventExecutable(runner, instance);
                case "eventBasedGateway":
                    return new EventBasedGatewayExecutable(runner, instance);
                case "callActivity":
                    return new CallActivityExecutable(runner, instance);
                case "serviceTask":
                    return new ServiceTaskExecutable(runner, instance);
                case "businessRuleTask":
                    return new BusinessRuleTaskExecutable(runner, instance);
                case "sendTask":
                    return new SendTaskExecutable(runner, instance);
                case "intermediateMessageThrowEvent":
                    return new MessageIntermediateThrowEventExecutable(runner, instance);
                case "messageEndEvent":
                    return new MessageEndEventExecutable(runner, instance);
                default:
                    return new IgnoredExecutable(runner, instance);
            }
        }

        static List<Executable> next(ProcessRunnerImpl runner) {
            List<HistoricActivityInstance> instances = runner.scenarioExecutor
                    .processEngine
                    .getHistoryService()
                    .createHistoricActivityInstanceQuery()
                    .processInstanceId(runner.processInstance.getId())
                    .unfinished()
                    .list();
            return Helpers.next(runner, instances);
        }
    }

    class Jobs {

        static JobExecutable newInstance(ProcessRunnerImpl runner, Job job) {
            JobEntity entity = (JobEntity) job;
            switch (entity.getJobHandlerType()) {
                case "async-continuation":
                    return new ContinuationExecutable(runner, job);
                case "timer-transition":
                case "timer-intermediate-transition":
                case "timer-start-event-subprocess":
                case "timer-task-listener":
                    return new TimerJobExecutable(runner, job);
                case "event":
                    return new ContinuationExecutable(runner, job);
                default:
                    throw new UnsupportedOperationException("not implemented: job handler type '"
                            + entity.getJobHandlerType() + "' (job " + job.getId()
                            + ") is not driven by the scenario runner");
            }
        }

        static List<Executable> next(ProcessRunnerImpl runner) {
            List<Job> jobs = runner.scenarioExecutor
                    .processEngine
                    .getManagementService()
                    .createJobQuery()
                    .processInstanceId(runner.processInstance.getId())
                    .list();
            return Helpers.next(runner, jobs);
        }
    }

    class Deferreds {

        /** Deferred actions are kept per scenario run, never shared between runs. */
        public static final class Registry {
            private final Map<String, List<DeferredExecutable>> executablesMap =
                    new HashMap<String, List<DeferredExecutable>>();
            private int sequence;

            int nextSequence() {
                return ++sequence;
            }
        }

        public static DeferredExecutable newInstance(
                ProcessRunnerImpl runner, HistoricActivityInstance instance, String period, Deferred action) {
            return new DeferredExecutable(runner, instance, period, action);
        }

        static List<Executable> next(ProcessRunnerImpl runner) {
            List<Executable> e = new ArrayList<Executable>();
            for (List<DeferredExecutable> executablesList : runner.scenarioExecutor.deferreds.executablesMap.values()) {
                e.addAll(executablesList);
            }
            return Helpers.first(e);
        }

        static void add(DeferredExecutable executable) {
            Registry registry = executable.runner.scenarioExecutor.deferreds;
            registry.executablesMap
                    .computeIfAbsent(executable.delegate.getId(), k -> new ArrayList<DeferredExecutable>())
                    .add(executable);
        }

        static void remove(DeferredExecutable executable) {
            Registry registry = executable.runner.scenarioExecutor.deferreds;
            String id = executable.delegate.getId();
            List<DeferredExecutable> e = registry.executablesMap.get(id);
            e.remove(executable);
            if (e.isEmpty()) registry.executablesMap.remove(id);
        }
    }

    class Helpers {

        static List<Executable> first(List<Executable> executables) {
            Collections.sort(executables);
            List<Executable> first = new ArrayList<Executable>();
            if (!executables.isEmpty()) first.add(executables.get(0));
            return first;
        }

        static List<Executable> next(ProcessRunnerImpl runner, List instances) {
            List<Executable> executables = new ArrayList<Executable>();
            for (Object instance : instances) {
                Executable executable = instance instanceof Job
                        ? Jobs.newInstance(runner, (Job) instance)
                        : Waitstates.newInstance(runner, (HistoricActivityInstance) instance);
                if (executable != null) executables.add(executable);
            }
            return first(executables);
        }
    }
}
