/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import java.util.ArrayList;
import java.util.List;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/**
 * A Fluxnova 7 plugin as extensions write them: records its lifecycle, adds an admin group, and (when asked) adds a
 * pre-parse listener that records each parsed process.
 */
public class ReferencePlugin extends AbstractProcessEnginePlugin {

    private final boolean withParseListener;
    private final List<String> lifecycle = new ArrayList<>();

    public ReferencePlugin() {
        this(false);
    }

    public ReferencePlugin(boolean withParseListener) {
        this.withParseListener = withParseListener;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        lifecycle.add("preInit:" + configuration.getProcessEngineName());
        List<String> adminGroups = configuration.getAdminGroups();
        if (adminGroups == null) {
            adminGroups = new ArrayList<>();
            configuration.setAdminGroups(adminGroups);
        }
        adminGroups.add("bridge-admins");
        if (withParseListener) {
            List<BpmnParseListener> listeners = configuration.getCustomPreBPMNParseListeners();
            if (listeners == null) {
                listeners = new ArrayList<>();
                configuration.setCustomPreBPMNParseListeners(listeners);
            }
            listeners.add(new AbstractBpmnParseListener() {
                @Override
                public void parseProcess(
                        org.finos.fluxnova.bpm.engine.impl.util.xml.Element processElement,
                        org.finos.fluxnova.bpm.engine.impl.persistence.entity.ProcessDefinitionEntity
                                processDefinition) {
                    Recorder.record("parsed:" + processElement.attribute("id"));
                }
            });
        }
    }

    @Override
    public void postInit(ProcessEngineConfigurationImpl configuration) {
        lifecycle.add("postInit:" + configuration.getProcessEngineName());
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        lifecycle.add("postProcessEngineBuild:" + processEngine.getName());
    }

    public List<String> lifecycle() {
        return List.copyOf(lifecycle);
    }
}
