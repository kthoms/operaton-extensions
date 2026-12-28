// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.history;

import org.finos.fluxnova.bpm.engine.impl.history.bridge.HistoryLevelFacade;

/**
 * Fluxnova 7's history level: the four built-in levels are the bridge views of Operaton's, so a level an extension
 * passes to {@code ProcessEngineConfigurationImpl#setHistoryLevel} reaches the engine unchanged. Fluxnova 7's
 * {@code isHistoryEventProduced} is not declared (its parameter type is not part of the bridge); a level an extension
 * implements itself is rejected by the conversion to Operaton, naming the class.
 */
public interface HistoryLevel {
    HistoryLevel HISTORY_LEVEL_NONE =
            new HistoryLevelFacade(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_NONE);

    HistoryLevel HISTORY_LEVEL_ACTIVITY =
            new HistoryLevelFacade(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_ACTIVITY);

    HistoryLevel HISTORY_LEVEL_AUDIT =
            new HistoryLevelFacade(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_AUDIT);

    HistoryLevel HISTORY_LEVEL_FULL =
            new HistoryLevelFacade(org.operaton.bpm.engine.impl.history.HistoryLevel.HISTORY_LEVEL_FULL);

    int getId();

    String getName();
}
