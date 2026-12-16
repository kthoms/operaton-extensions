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
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;

/**
 * Whether the calling user may read a process instance, running or ended: the reads go through the engine's query
 * API, so its authorizations and tenant check apply.
 */
final class ReadableCmd implements Command<Boolean> {

    private final String processInstanceId;

    ReadableCmd(String processInstanceId) {
        this.processInstanceId = processInstanceId;
    }

    @Override
    public Boolean execute(CommandContext commandContext) {
        ProcessEngineConfigurationImpl configuration = commandContext.getProcessEngineConfiguration();
        return configuration
                                .getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(processInstanceId)
                                .count()
                        > 0
                || configuration
                                .getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(processInstanceId)
                                .count()
                        > 0;
    }
}
