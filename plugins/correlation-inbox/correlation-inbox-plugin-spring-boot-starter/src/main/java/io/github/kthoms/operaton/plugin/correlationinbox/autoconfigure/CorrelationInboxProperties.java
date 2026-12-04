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
package io.github.kthoms.operaton.plugin.correlationinbox.autoconfigure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.correlation-inbox.*}; mapped one to one onto the plugin. */
@ConfigurationProperties(prefix = CorrelationInboxProperties.PREFIX)
public class CorrelationInboxProperties {

    public static final String PREFIX = "operaton.extensions.plugin.correlation-inbox";

    /** Register the plugin and the CorrelationInbox bean at all. */
    private boolean enabled = true;

    /** Delay after the first delivery attempt without a match. */
    private Duration initialDelay = Duration.ofSeconds(10);

    /** Factor between two delays, at least 1. */
    private double backoffMultiplier = 2.0;

    /** Upper bound of the delay between two attempts. */
    private Duration maxDelay = Duration.ofHours(1);

    /** Attempts without a match until an entry is dead. */
    private int maxAttempts = 10;

    /** Time to live of messages that bring none; unset means no expiry (tried until max attempts). */
    private Duration defaultTtl;

    /** Retries of a delivery job for failures other than "no match". */
    private int jobRetries = 3;

    /** Create the inbox table if missing; unset follows the engine (create unless databaseSchemaUpdate is false). */
    private Boolean createTable;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Duration getInitialDelay() {
        return initialDelay;
    }

    public void setInitialDelay(Duration initialDelay) {
        this.initialDelay = initialDelay;
    }

    public double getBackoffMultiplier() {
        return backoffMultiplier;
    }

    public void setBackoffMultiplier(double backoffMultiplier) {
        this.backoffMultiplier = backoffMultiplier;
    }

    public Duration getMaxDelay() {
        return maxDelay;
    }

    public void setMaxDelay(Duration maxDelay) {
        this.maxDelay = maxDelay;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public Duration getDefaultTtl() {
        return defaultTtl;
    }

    public void setDefaultTtl(Duration defaultTtl) {
        this.defaultTtl = defaultTtl;
    }

    public int getJobRetries() {
        return jobRetries;
    }

    public void setJobRetries(int jobRetries) {
        this.jobRetries = jobRetries;
    }

    public Boolean getCreateTable() {
        return createTable;
    }

    public void setCreateTable(Boolean createTable) {
        this.createTable = createTable;
    }
}
