/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import io.cucumber.core.cli.Main;
import org.junit.jupiter.api.Test;

/**
 * The Cucumber artifact of the released CIB seven platform-scenario extension on an Operaton engine: its plugin
 * deploys the {@code @Deployment} of a {@code @When} step on the engine of {@code camunda.cfg.xml}, the feature runs
 * the scenario, and the plugin deletes the deployment (and writes the scenario report) afterwards.
 */
class ScenarioCucumberVerificationTest {

    @Test
    void cucumberPluginDeploysAndRunsAFeature() {
        byte exit = Main.run(
                new String[] {
                    "--glue",
                    "io.github.kthoms.operaton.plugin.cibsevenbridge.verification.cucumber",
                    "--plugin",
                    "org.cibseven.community.scenario.cucumber.CamundaCucumberPlugin",
                    "classpath:features/order.feature"
                },
                Thread.currentThread().getContextClassLoader());

        assertThat(exit).as("Cucumber exit status").isZero();
    }
}
