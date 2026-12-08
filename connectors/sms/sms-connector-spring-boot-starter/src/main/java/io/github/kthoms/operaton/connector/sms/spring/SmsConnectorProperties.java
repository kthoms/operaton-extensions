/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.spring;

import io.github.kthoms.operaton.connector.sms.SmsConnectorPlugin;
import io.github.kthoms.operaton.connector.sms.SmsProviderConfig;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.sms.*}; they only map onto the connector's configuration. */
@ConfigurationProperties("operaton.extensions.connector.sms")
public class SmsConnectorProperties {

    /** Provider configuration used when a task names none; optional when exactly one is configured. */
    private String defaultConfig;

    /**
     * The retry cycle of failed send jobs (deliveryMode JOB): {@code R5/PT1M} (five attempts, one minute apart) or a
     * list of durations ({@code PT1M,PT10M,PT1H}).
     */
    private String jobRetryTimeCycle = SmsConnectorPlugin.DEFAULT_JOB_RETRY_TIME_CYCLE;

    /** The priority of send jobs (default 0). */
    private long jobPriority;

    /**
     * The longest text written into a String variable from external data (provider message ids, statuses, error
     * codes), 1 to 4000. Default 2000: Operaton's Oracle schema stores String variables in NVARCHAR2(2000); on other
     * databases it may be raised to 4000.
     */
    private int stringVariableLimit = SmsProviderRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named provider configurations. */
    private Map<String, SmsProviderConfig> providers = new LinkedHashMap<>();

    /** The delivery-status callback endpoint. */
    private final Callback callback = new Callback();

    public String getDefaultConfig() {
        return defaultConfig;
    }

    public void setDefaultConfig(String defaultConfig) {
        this.defaultConfig = defaultConfig;
    }

    public long getJobPriority() {
        return jobPriority;
    }

    public void setJobPriority(long jobPriority) {
        this.jobPriority = jobPriority;
    }

    public String getJobRetryTimeCycle() {
        return jobRetryTimeCycle;
    }

    public void setJobRetryTimeCycle(String jobRetryTimeCycle) {
        this.jobRetryTimeCycle = jobRetryTimeCycle;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, SmsProviderConfig> getProviders() {
        return providers;
    }

    public void setProviders(Map<String, SmsProviderConfig> providers) {
        this.providers = providers;
    }

    public Callback getCallback() {
        return callback;
    }

    /** {@code operaton.extensions.connector.sms.callback.*}. */
    public static class Callback {

        /** Whether the callback endpoint is registered in a servlet web application. */
        private boolean enabled = true;

        /** The path prefix of the endpoint; a configuration's callbacks arrive at {@code <base-path>/<name>}. */
        private String basePath = "/operaton-sms/callbacks";

        /** How many correlated references are remembered to answer repeated callbacks without a query. */
        private int rememberedReferences = SmsCallbackHandler.DEFAULT_REMEMBERED_REFERENCES;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBasePath() {
            return basePath;
        }

        public void setBasePath(String basePath) {
            this.basePath = basePath;
        }

        public int getRememberedReferences() {
            return rememberedReferences;
        }

        public void setRememberedReferences(int rememberedReferences) {
            this.rememberedReferences = rememberedReferences;
        }
    }
}
