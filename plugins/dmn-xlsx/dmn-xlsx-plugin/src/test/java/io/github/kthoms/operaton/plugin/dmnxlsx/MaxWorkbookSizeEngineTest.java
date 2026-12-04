/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.dmnxlsx;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The workbook size limit on a real embedded engine: the boundary passes, one row more fails. */
class MaxWorkbookSizeEngineTest {

    static final byte[] SMALL = Workbooks.discountTable();

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .configurator(cfg -> {
                XlsxDmnPlugin plugin = new XlsxDmnPlugin();
                plugin.setMaxWorkbookBytes(SMALL.length);
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .closeEngineAfterAllTests()
            .build();

    @AfterEach
    void tearDown() {
        ProcessEngine processEngine = engine.getProcessEngine();
        for (Deployment deployment :
                processEngine.getRepositoryService().createDeploymentQuery().list()) {
            processEngine.getRepositoryService().deleteDeployment(deployment.getId(), true);
        }
    }

    @Test
    void aWorkbookExactlyAtTheLimitIsConverted() {
        Deployment deployment = engine.getProcessEngine()
                .getRepositoryService()
                .createDeployment()
                .addInputStream("discount.dmn.xlsx", Workbooks.stream(SMALL))
                .deploy();

        assertThat(engine.getProcessEngine().getRepositoryService().getDeploymentResourceNames(deployment.getId()))
                .containsExactlyInAnyOrder("discount.dmn.xlsx", "discount.dmn");
    }

    @Test
    void aLargerWorkbookFailsTheDeploymentBeforeItIsParsed() {
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[] {"tier", "amount", "discount"});
        for (int i = 0; i < 300; i++) {
            rows.add(new Object[] {"tier" + i, i, 0.01});
        }
        byte[] big = Workbooks.sheet("discount", rows.toArray(new Object[0][]));
        assertThat(big.length).isGreaterThan(SMALL.length);

        assertThatThrownBy(() -> engine.getProcessEngine()
                        .getRepositoryService()
                        .createDeployment()
                        .addInputStream("discount.dmn.xlsx", Workbooks.stream(big))
                        .deploy())
                .isInstanceOf(ProcessEngineException.class)
                .hasMessageContaining("DMN from Excel: cannot convert 'discount.dmn.xlsx': the workbook has "
                        + big.length + " bytes, more than the limit of " + SMALL.length
                        + " bytes (maxWorkbookBytes)");

        assertThat(engine.getProcessEngine()
                        .getRepositoryService()
                        .createDeploymentQuery()
                        .count())
                .isZero();
    }
}
