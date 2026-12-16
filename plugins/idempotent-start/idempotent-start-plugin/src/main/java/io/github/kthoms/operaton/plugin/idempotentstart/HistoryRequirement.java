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

import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.history.HistoryLevel;
import org.operaton.bpm.engine.impl.history.event.HistoryEventTypes;

/**
 * A rule with a finished window reads ended instances from the engine's history table, so the engine must write
 * the end of process instances there: a history level that produces the process instance end event and the
 * engine's default database history handler. Stateless.
 */
final class HistoryRequirement {

    private HistoryRequirement() {}

    /** True when the history level is already known (it is not for {@code history=auto} before the engine is built). */
    static boolean decidable(ProcessEngineConfigurationImpl configuration) {
        return configuration.getHistoryLevel() != null;
    }

    /**
     * The plugin follows a migration or a business key change through the engine's process instance update and
     * migrate history events ({@link KeyTracker}); they are produced from the history level {@code activity} on.
     *
     * @throws IdempotentStartException when the history level does not produce them and untracked changes were not
     *     explicitly allowed
     */
    static void checkTracking(ProcessEngineConfigurationImpl configuration, boolean allowUntrackedKeyChanges) {
        if (allowUntrackedKeyChanges) {
            return;
        }
        HistoryLevel level = configuration.getHistoryLevel();
        if (level == null
                || !level.isHistoryEventProduced(HistoryEventTypes.PROCESS_INSTANCE_UPDATE, null)
                || !level.isHistoryEventProduced(HistoryEventTypes.PROCESS_INSTANCE_MIGRATE, null)) {
            throw new IdempotentStartException("The idempotent start plugin follows business key changes and"
                    + " migrations of guarded instances through the engine's history events, but the history level '"
                    + (level == null ? configuration.getHistory() : level.getName()) + "' does not produce them; use"
                    + " the history level activity, audit or full, or set allowUntrackedKeyChanges=true to accept"
                    + " that a changed business key or a migration to another guarded definition is not guarded");
        }
    }

    /**
     * @throws IdempotentStartException when the rule has a finished window and the engine does not write ended
     *     process instances to its history table
     */
    static void check(ProcessEngineConfigurationImpl configuration, StartRule rule) {
        if (rule.finishedWindow() == null) {
            return;
        }
        HistoryLevel level = configuration.getHistoryLevel();
        if (level == null || !level.isHistoryEventProduced(HistoryEventTypes.PROCESS_INSTANCE_END, null)) {
            throw new IdempotentStartException("The rule for '" + rule.pattern() + "' has a finished window ("
                    + rule.finishedWindow() + "), which reads ended process instances from the history, but the"
                    + " engine's history level '" + (level == null ? configuration.getHistory() : level.getName())
                    + "' does not record them; use the history level activity, audit or full, or remove the window");
        }
        if (!configuration.isEnableDefaultDbHistoryEventHandler()) {
            throw new IdempotentStartException("The rule for '" + rule.pattern() + "' has a finished window ("
                    + rule.finishedWindow() + "), which reads ended process instances from the history table, but"
                    + " the engine's default database history handler is switched off"
                    + " (enableDefaultDbHistoryEventHandler=false); switch it on or remove the window");
        }
    }
}
