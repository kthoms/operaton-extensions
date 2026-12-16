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
package io.github.kthoms.operaton.plugin.idempotentstart.spring;

import io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.idempotent-start.*}; mapped one to one onto the plugin. */
@ConfigurationProperties(prefix = IdempotentStartProperties.PREFIX)
public class IdempotentStartProperties {

    public static final String PREFIX = "operaton.extensions.plugin.idempotent-start";

    /** Register the plugin at all. */
    private boolean enabled = true;

    /** The rules, in matching order: the first rule whose pattern matches a definition key applies. */
    private List<Rule> rules = new ArrayList<>();

    /** Create the table if missing; unset follows the engine (create unless databaseSchemaUpdate is false). */
    private Boolean createTable;

    /**
     * Accept that business key changes and migrations are not followed when the history level does not produce the
     * engine's process instance update and migrate events (history none); otherwise such an engine refuses to start.
     */
    private boolean allowUntrackedKeyChanges;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<Rule> getRules() {
        return rules;
    }

    public void setRules(List<Rule> rules) {
        this.rules = rules;
    }

    public Boolean getCreateTable() {
        return createTable;
    }

    public void setCreateTable(Boolean createTable) {
        this.createTable = createTable;
    }

    public boolean isAllowUntrackedKeyChanges() {
        return allowUntrackedKeyChanges;
    }

    public void setAllowUntrackedKeyChanges(boolean allowUntrackedKeyChanges) {
        this.allowUntrackedKeyChanges = allowUntrackedKeyChanges;
    }

    /** One rule: {@code rules[n].pattern}, {@code rules[n].mode}, {@code rules[n].finished-window}. */
    public static class Rule {

        /** A process definition key, or a pattern in which * stands for any characters. */
        private String pattern;

        /** What a duplicate start does: reject or return-existing. */
        private DuplicateStartMode mode;

        /** Also count instances that ended within this duration; unset counts running instances only. */
        private Duration finishedWindow;

        public String getPattern() {
            return pattern;
        }

        public void setPattern(String pattern) {
            this.pattern = pattern;
        }

        public DuplicateStartMode getMode() {
            return mode;
        }

        public void setMode(DuplicateStartMode mode) {
            this.mode = mode;
        }

        public Duration getFinishedWindow() {
            return finishedWindow;
        }

        public void setFinishedWindow(Duration finishedWindow) {
            this.finishedWindow = finishedWindow;
        }
    }
}
