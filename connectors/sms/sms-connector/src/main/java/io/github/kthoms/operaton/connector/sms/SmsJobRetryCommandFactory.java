/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.util.Objects;
import org.operaton.bpm.engine.impl.bpmn.parser.FailedJobRetryConfiguration;
import org.operaton.bpm.engine.impl.cmd.DefaultJobRetryCmd;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.jobexecutor.FailedJobCommandFactory;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.pvm.process.ActivityImpl;

/**
 * Applies the plugin's retry cycle to failed {@value SmsSendJobHandler#TYPE} jobs and hands every other failed job to
 * the engine's own factory. The engine applies a {@code failedJobRetryTimeCycle} only to the jobs of BPMN activities
 * and retries other job types at once; this factory uses the engine's own strategy ({@link DefaultJobRetryCmd}) with
 * the plugin's cycle instead. Before the last retry is used up it binds the job to its process instance's execution
 * (when the instance still runs), so the engine's {@code failedJob} incident is recorded on the process instance, at
 * the activity the instance waits in. From then on the job belongs to the instance: its end or cancellation deletes
 * the job, its stored message and the incident, and migration of the instance is refused until the job is retried
 * successfully or deleted.
 */
final class SmsJobRetryCommandFactory implements FailedJobCommandFactory {

    private final FailedJobCommandFactory engineFactory;
    private final FailedJobRetryConfiguration retryCycle;

    SmsJobRetryCommandFactory(FailedJobCommandFactory engineFactory, FailedJobRetryConfiguration retryCycle) {
        this.engineFactory = Objects.requireNonNull(engineFactory, "engineFactory");
        this.retryCycle = Objects.requireNonNull(retryCycle, "retryCycle");
    }

    FailedJobCommandFactory engineFactory() {
        return engineFactory;
    }

    @Override
    public Command<Object> getCommand(String jobId, Throwable exception) {
        return new SmsJobRetryCmd(jobId, exception);
    }

    private final class SmsJobRetryCmd extends DefaultJobRetryCmd {

        SmsJobRetryCmd(String jobId, Throwable exception) {
            super(jobId, exception);
        }

        @Override
        public Object execute(CommandContext commandContext) {
            JobEntity job = commandContext.getJobManager().findJobById(jobId);
            if (job == null || !SmsSendJobHandler.TYPE.equals(job.getJobHandlerType())) {
                return engineFactory.getCommand(jobId, exception).execute(commandContext);
            }
            executeCustomStrategy(commandContext, job, null);
            return null;
        }

        @Override
        public FailedJobRetryConfiguration getFailedJobRetryConfiguration(JobEntity job, ActivityImpl activity) {
            return retryCycle;
        }

        @Override
        protected void decrementRetries(JobEntity job) {
            boolean decrements = exception == null || shouldDecrementRetriesFor(exception);
            if (decrements && job.getRetries() <= 1 && job.getExecutionId() == null) {
                CommandContext commandContext = Context.getCommandContext();
                String processInstanceId = SmsSendJobHandler.processInstanceId(
                        commandContext, new SmsSendJobHandler.Configuration(job.getJobHandlerConfigurationRaw()));
                ExecutionEntity processInstance = processInstanceId == null
                        ? null
                        : commandContext.getExecutionManager().findExecutionById(processInstanceId);
                if (processInstance != null) {
                    job.setExecution(processInstance);
                    // the root execution of a waiting instance has no activity: the incident created in this command
                    // shows where the instance waits (the job does not keep it: its activity is not persisted)
                    job.setActivityId(waitingActivity(processInstance));
                }
            }
            super.decrementRetries(job);
        }

        /** The activity of the first execution in the tree that has one, or {@code null}. */
        private static String waitingActivity(ExecutionEntity execution) {
            if (execution.getActivityId() != null) {
                return execution.getActivityId();
            }
            for (ExecutionEntity child : execution.getExecutions()) {
                String activity = waitingActivity(child);
                if (activity != null) {
                    return activity;
                }
            }
            return null;
        }
    }
}
