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
package io.github.kthoms.operaton.plugin.correlationinbox;

import java.time.Instant;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Test access to the inside of the plugin: a delivery job for an entry, and a row removed by hand. */
final class InboxJobFixture {

    private InboxJobFixture() {}

    static void scheduleFor(ProcessEngineExtension engine, String entryId) {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        CorrelationInboxJobHandler handler =
                (CorrelationInboxJobHandler) configuration.getJobHandlers().get(CorrelationInboxJobHandler.TYPE);
        configuration.getCommandExecutorTxRequired().execute(commandContext -> {
            handler.schedule(commandContext, entryId, null, Instant.now());
            return null;
        });
    }

    static void deleteRow(ProcessEngineExtension engine, String entryId) {
        ProcessEngineConfigurationImpl configuration =
                (ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration();
        CorrelationInboxJobHandler handler =
                (CorrelationInboxJobHandler) configuration.getJobHandlers().get(CorrelationInboxJobHandler.TYPE);
        configuration.getCommandExecutorTxRequired().execute(commandContext -> {
            try (var statement = handler.connection(commandContext)
                    .prepareStatement("DELETE FROM " + InboxSettings.TABLE + " WHERE ID_ = ?")) {
                statement.setString(1, entryId);
                statement.executeUpdate();
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
            return null;
        });
    }
}
