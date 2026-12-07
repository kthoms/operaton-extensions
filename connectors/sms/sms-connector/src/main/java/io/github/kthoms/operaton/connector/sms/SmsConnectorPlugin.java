/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.impl.bpmn.parser.FailedJobRetryConfiguration;
import org.operaton.bpm.engine.impl.calendar.DurationHelper;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.jobexecutor.JobHandler;
import org.operaton.bpm.engine.impl.util.ParseUtil;

/**
 * Engine plugin that gives the {@code sms-send} connector and {@link
 * io.github.kthoms.operaton.connector.sms.delegate.SmsSendDelegate} their named provider
 * configurations, and registers the job handler of {@link DeliveryMode#JOB} ({@value SmsSendJobHandler#TYPE}) with
 * its retry cycle. Invalid configuration stops the engine from starting. Every engine that shares the database must
 * register the plugin, because any of them may run a send job.
 *
 * <pre>{@code
 * SmsProviderConfig twilio = new SmsProviderConfig();
 * twilio.setProvider("twilio");
 * twilio.setAccountSid(System.getenv("TWILIO_ACCOUNT_SID"));
 * twilio.setAuthToken(System.getenv("TWILIO_AUTH_TOKEN"));
 * twilio.setFrom("+15005550006");
 * SmsConnectorPlugin plugin = new SmsConnectorPlugin();
 * plugin.setProviders(Map.of("twilio", twilio));
 * configuration.getProcessEnginePlugins().add(plugin);
 * }</pre>
 *
 * <p>Thread-safe once the engine is built.
 */
public class SmsConnectorPlugin extends AbstractProcessEnginePlugin {

    /** The default retry cycle of send jobs: five attempts, one minute apart. */
    public static final String DEFAULT_JOB_RETRY_TIME_CYCLE = "R5/PT1M";

    private Map<String, SmsProviderConfig> providers = new LinkedHashMap<>();
    private String defaultConfig;
    private String jobRetryTimeCycle = DEFAULT_JOB_RETRY_TIME_CYCLE;
    private Integer stringVariableLimit;
    private long jobPriority;
    private SmsProviderRegistry registry;
    private SmsSendJobHandler jobHandler;
    private FailedJobRetryConfiguration retryCycle;

    public SmsConnectorPlugin() {}

    /** Uses an existing registry (for example a Spring bean). */
    public SmsConnectorPlugin(SmsProviderRegistry registry) {
        this.registry = registry;
    }

    /** The provider configurations by name. */
    public void setProviders(Map<String, SmsProviderConfig> providers) {
        this.providers = new LinkedHashMap<>(providers);
    }

    /** The configuration used when a task names none; optional when exactly one is configured. */
    public void setDefaultConfig(String defaultConfig) {
        this.defaultConfig = defaultConfig;
    }

    /**
     * The retry cycle of failed send jobs, as in {@code operaton:failedJobRetryTimeCycle}: a repeating ISO 8601
     * interval ({@code R5/PT1M}: five attempts, one minute apart) or a list of durations ({@code PT1M,PT10M,PT1H}).
     * Default {@value #DEFAULT_JOB_RETRY_TIME_CYCLE}. Expressions are not supported.
     */
    public void setJobRetryTimeCycle(String jobRetryTimeCycle) {
        this.jobRetryTimeCycle = jobRetryTimeCycle;
    }

    public String getJobRetryTimeCycle() {
        return jobRetryTimeCycle;
    }

    /**
     * The priority of send jobs (default 0); a job executor with {@code jobExecutorPriorityRangeMin} above it never
     * runs them.
     */
    public void setJobPriority(long jobPriority) {
        this.jobPriority = jobPriority;
    }

    public long getJobPriority() {
        return jobPriority;
    }

    /**
     * The longest text written into a String variable from external data (provider message ids, statuses, error
     * codes), 1 to {@value SmsProviderRegistry#MAX_STRING_VARIABLE_LIMIT}; default {@value
     * SmsProviderRegistry#DEFAULT_STRING_VARIABLE_LIMIT}, because Operaton's Oracle schema stores String variables in
     * {@code NVARCHAR2(2000)}. Other databases hold 4000. With a registry passed to the constructor, set it there.
     */
    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /** The limit in effect: the registry's once the engine initialised the plugin. */
    public synchronized int getStringVariableLimit() {
        if (registry != null) {
            return registry.stringVariableLimit();
        }
        return stringVariableLimit != null ? stringVariableLimit : SmsProviderRegistry.DEFAULT_STRING_VARIABLE_LIMIT;
    }

    @Override
    public synchronized void preInit(ProcessEngineConfigurationImpl configuration) {
        if (registry == null) {
            registry = new SmsProviderRegistry(
                    providers,
                    defaultConfig,
                    stringVariableLimit != null
                            ? stringVariableLimit
                            : SmsProviderRegistry.DEFAULT_STRING_VARIABLE_LIMIT);
        } else if (stringVariableLimit != null && stringVariableLimit != registry.stringVariableLimit()) {
            throw new SmsException("stringVariableLimit " + stringVariableLimit + " of the SMS connector plugin differs"
                    + " from the limit " + registry.stringVariableLimit() + " of the registry it was given; set it on"
                    + " the registry");
        }
        retryCycle = parseRetryCycle(jobRetryTimeCycle);
        jobHandler = new SmsSendJobHandler(this::getRegistry, retryCycle.getRetries(), jobPriority);

        // the engine's default list may be immutable: copy it
        List<JobHandler<?>> custom = new ArrayList<>();
        if (configuration.getCustomJobHandlers() != null) {
            custom.addAll(configuration.getCustomJobHandlers());
        }
        for (JobHandler<?> existing : custom) {
            if (SmsSendJobHandler.TYPE.equals(existing.getType())) {
                throw new SmsException("A job handler of the type '" + SmsSendJobHandler.TYPE
                        + "' is already registered: " + existing.getClass().getName()
                        + "; register the SmsConnectorPlugin only once per engine");
            }
        }
        custom.add(jobHandler);
        configuration.setCustomJobHandlers(custom);
    }

    @Override
    public synchronized void postInit(ProcessEngineConfigurationImpl configuration) {
        if (configuration.getJobHandlers().get(SmsSendJobHandler.TYPE) != jobHandler) {
            throw new SmsException("The job handler type '" + SmsSendJobHandler.TYPE
                    + "' is used by another job handler; SMS send jobs cannot run");
        }
        if (configuration.getFailedJobCommandFactory() == null) {
            throw new SmsException("The process engine has no failed-job command factory after its initialisation");
        }
        // read by every new command context, so wrapping it here covers every job failure
        configuration.setFailedJobCommandFactory(
                new SmsJobRetryCommandFactory(configuration.getFailedJobCommandFactory(), retryCycle));
    }

    /** The registry, available after the engine configuration was initialised. */
    public synchronized SmsProviderRegistry getRegistry() {
        if (registry == null) {
            throw new IllegalStateException("The SMS connector plugin was not initialised by a process engine yet");
        }
        return registry;
    }

    static FailedJobRetryConfiguration parseRetryCycle(String cycle) {
        if (cycle == null || cycle.isBlank()) {
            throw new SmsException("jobRetryTimeCycle of the SMS connector must not be empty");
        }
        if (cycle.contains("${") || cycle.contains("#{")) {
            throw new SmsException(
                    "jobRetryTimeCycle of the SMS connector must be a time cycle, not an expression: '" + cycle + "'");
        }
        FailedJobRetryConfiguration parsed = ParseUtil.parseRetryIntervals(cycle.trim());
        if (parsed == null || parsed.getRetries() < 1 || parsed.getRetryIntervals() == null) {
            throw new SmsException("jobRetryTimeCycle of the SMS connector is not a valid retry cycle: '" + cycle
                    + "' (examples: R5/PT1M, PT1M,PT10M,PT1H)");
        }
        for (String interval : parsed.getRetryIntervals()) {
            try {
                new DurationHelper(interval);
            } catch (Exception e) {
                throw new SmsException(
                        "jobRetryTimeCycle of the SMS connector has an invalid interval '" + interval + "'", e);
            }
        }
        return parsed;
    }
}
