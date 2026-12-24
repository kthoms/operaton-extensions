/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.cibseven.bpm.engine.test.Deployment;
import org.cibseven.community.scenario.ProcessScenario;
import org.cibseven.community.scenario.Scenario;
import org.cibseven.community.scenario.report.junit.ProcessEngineExtensionWithReporting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The report artifact of the released CIB seven platform-scenario extension on an Operaton engine: the JUnit 5
 * extension with reporting writes the process scenario report of a test (the process colored by the activities of the
 * run).
 */
@ExtendWith(ProcessEngineExtensionWithReporting.class)
class ScenarioReportVerificationTest {

    private static final Path REPORT_ROOT = Path.of("target", "camunda-reports");
    private static final String TEST_NAME = "reportingExtensionWritesTheProcessScenarioReport";

    @BeforeAll
    static void deleteStaleReports() throws IOException {
        if (Files.isDirectory(REPORT_ROOT)) {
            try (Stream<Path> files = Files.walk(REPORT_ROOT)) {
                for (Path stale : files.filter(Files::isRegularFile)
                        .filter(f -> f.toString().toLowerCase().contains(TEST_NAME.toLowerCase()))
                        .toList()) {
                    Files.delete(stale);
                }
            }
        }
    }

    /** The reporting extension's {@code afterTestExecution} runs after the method: the report is read after all tests. */
    @AfterAll
    static void theReportIsColoredByTheCompletedActivities() throws IOException {
        assertThat(REPORT_ROOT).isDirectory();
        List<Path> reports;
        try (Stream<Path> files = Files.walk(REPORT_ROOT)) {
            reports = files.filter(Files::isRegularFile)
                    .filter(f -> f.toString().toLowerCase().contains(TEST_NAME.toLowerCase()))
                    .toList();
        }
        assertThat(reports)
                .as("report files of %s under %s", TEST_NAME, REPORT_ROOT)
                .isNotEmpty();
        // COMPLETED_OUTER of the scenario report's coloring: every activity of the finished run is colored
        assertThat(reports).anySatisfy(report -> assertThat(read(report)).contains("rgb(67, 160, 71)"));
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    @Deployment(resources = "scenario-report-process.bpmn")
    void reportingExtensionWritesTheProcessScenarioReport() {
        ProcessScenario scenario = mock(ProcessScenario.class);
        when(scenario.waitsAtUserTask("approve")).thenReturn(task -> task.complete());

        Scenario.run(scenario).startByKey("scenarioReportProcess").execute();

        verify(scenario, times(1)).hasFinished("end");
    }
}
