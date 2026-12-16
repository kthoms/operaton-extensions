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

import java.util.List;
import org.operaton.bpm.engine.impl.history.event.HistoricProcessInstanceEventEntity;
import org.operaton.bpm.engine.impl.history.event.HistoryEvent;
import org.operaton.bpm.engine.impl.history.event.HistoryEventTypes;
import org.operaton.bpm.engine.impl.history.handler.HistoryEventHandler;

/**
 * Keeps the guard row with its instance when the instance changes after its start. The engine has no listener for
 * these changes, but it produces a history event for each: {@code DelegateExecution.setProcessBusinessKey} a process
 * instance update event ({@code PvmExecutionImpl.setProcessBusinessKey}), a migration a process instance migrate event
 * after the new definition is set ({@code MigratingActivityInstance.migrateState} then {@code migrateHistory}). The
 * plugin registers this handler in {@code customHistoryEventHandlers}, which the engine calls next to its database
 * handler, inside the command that made the change; {@link Guard#reconcile} moves or releases the row there, and a
 * duplicate new key fails that command.
 *
 * <p>The events exist only from the history level {@code activity} on; the plugin refuses to start the engine
 * otherwise unless {@code allowUntrackedKeyChanges} is set (see {@link HistoryRequirement#checkTracking}). Stateless
 * apart from the immutable guard; thread-safe.
 */
final class KeyTracker implements HistoryEventHandler {

    private final Guard guard;

    KeyTracker(Guard guard) {
        this.guard = guard;
    }

    @Override
    public void handleEvent(HistoryEvent event) {
        if (!(event instanceof HistoricProcessInstanceEventEntity)) {
            return;
        }
        boolean migrated = event.isEventOfType(HistoryEventTypes.PROCESS_INSTANCE_MIGRATE);
        boolean updated = event.isEventOfType(HistoryEventTypes.PROCESS_INSTANCE_UPDATE);
        // an update keeps the definition: only instances of a guarded definition can have a row to move
        if (migrated
                || (updated
                        && (event.getProcessDefinitionKey() == null
                                || guard.rules()
                                        .match(event.getProcessDefinitionKey())
                                        .isPresent()))) {
            guard.reconcile(EngineAccess.commandContext(), event.getProcessInstanceId());
        }
    }

    @Override
    public void handleEvents(List<HistoryEvent> events) {
        events.forEach(this::handleEvent);
    }
}
