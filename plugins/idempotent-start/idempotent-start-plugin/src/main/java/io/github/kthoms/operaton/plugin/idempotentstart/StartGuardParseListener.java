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

import org.operaton.bpm.engine.delegate.ExecutionListener;
import org.operaton.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.operaton.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity;
import org.operaton.bpm.engine.impl.util.xml.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adds the {@link StartGuardListener} to every process definition whose key matches a rule, when the engine
 * parses it: on deployment and when a deployed definition is loaded into the deployment cache (after a restart),
 * so a rule also applies to definitions deployed before the plugin was configured. Immutable and thread-safe.
 */
final class StartGuardParseListener implements BpmnParseListener {

    private static final Logger LOG = LoggerFactory.getLogger(StartGuardParseListener.class);

    private final Guard guard;

    StartGuardParseListener(Guard guard) {
        this.guard = guard;
    }

    @Override
    public void parseProcess(Element processElement, ProcessDefinitionEntity processDefinition) {
        String key = processDefinition.getKey();
        guard.rules().match(key).ifPresent(rule -> {
            StartGuardListener listener = new StartGuardListener(key, rule, guard);
            // first among the start listeners: a refused start has run none of the model's listeners
            processDefinition.addBuiltInListener(ExecutionListener.EVENTNAME_START, listener, 0);
            processDefinition.addBuiltInListener(ExecutionListener.EVENTNAME_END, listener);
            LOG.debug("Process definition '{}' is guarded by the rule {}", key, rule);
        });
    }
}
