/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import java.util.ArrayList;
import org.finos.fluxnova.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;

/** Replaces the custom post parse and transform listener lists with fresh empty ones, as some extensions do. */
public class ListReplacingPlugin extends AbstractProcessEnginePlugin {

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        configuration.setCustomPostBPMNParseListeners(new ArrayList<>());
        configuration.setCustomPostCmmnTransformListeners(new ArrayList<>());
    }
}
