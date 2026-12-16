/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines;

import static io.github.kthoms.operaton.plugin.sladeadlines.EngineFixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** A default SLA for a key that the model itself declares an SLA for: the model wins. */
class DefaultSlaPrecedenceTest {

    static final SlaDeadlinesPlugin PLUGIN = new SlaDeadlinesPlugin();

    static {
        PLUGIN.addDefaultSla("support-ticket", "PT1M");
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> cfg.getProcessEnginePlugins().add(PLUGIN))
            .closeEngineAfterAllTests()
            .build();

    ProcessEngine processEngine;

    @BeforeEach
    void setUp() {
        processEngine = engine.getProcessEngine();
        EngineFixtures.clockAt(T0);
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        EngineFixtures.cleanUp(processEngine);
    }

    @Test
    void anSlaDeclaredInTheModelWinsOverTheDefaultOfItsKey() {
        EngineFixtures.deploy(processEngine, "support-ticket");

        String id = EngineFixtures.start(processEngine, "support-ticket", "T-1");

        assertThat(EngineFixtures.jobs(processEngine, id))
                .extracting(EngineFixtures::due)
                .containsExactly(T0.plus(Duration.ofHours(4)), T0.plus(Duration.ofHours(8)));
    }
}
