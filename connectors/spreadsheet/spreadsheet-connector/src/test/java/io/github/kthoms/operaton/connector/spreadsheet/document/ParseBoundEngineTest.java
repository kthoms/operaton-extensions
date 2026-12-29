/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.document;

import static io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.spreadsheet.connector.SpreadsheetDelegate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * A read that hits the parse bound fails the job of the service task and ends in an incident that names the setting:
 * the failure reaches the engine as an incident, never as an empty result. The service is built with a probe that
 * blocks the parse thread, so the tests are deterministic.
 */
class ParseBoundEngineTest {

    private static final AtomicReference<SpreadsheetDelegate> DELEGATE = new AtomicReference<>();

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                List<ProcessEnginePlugin> none = new ArrayList<>();
                configuration.setProcessEnginePlugins(none);
                Map<Object, Object> beans = new HashMap<>();
                beans.put("spreadsheet", (JavaDelegate)
                        execution -> DELEGATE.get().execute(execution));
                configuration.setBeans(beans);
            })
            .build();

    private SpreadsheetService service;

    @AfterEach
    void closeService() {
        if (service != null) {
            service.close();
        }
    }

    private static Settings settings(long timeoutMillis, int slots) {
        return new Settings(
                Settings.DEFAULT_MAX_DOCUMENT_BYTES,
                100,
                10,
                100,
                10L * 1024 * 1024,
                100,
                Settings.DEFAULT_MAX_CELLS,
                timeoutMillis,
                slots);
    }

    private static Runnable blockUntilInterrupted() {
        return () -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
    }

    private ProcessInstance startAsync() {
        return engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "read-delegate-async",
                        Variables.putValueTyped(
                                "upload",
                                Variables.fileValue("products.csv")
                                        .file(fixture("products.csv"))
                                        .create()));
    }

    private Incident failThreeTimes(ProcessInstance instance, String expectedMessage) {
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .hasMessageContaining(expectedMessage);
        }
        List<Incident> incidents = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        return incidents.get(0);
    }

    @Test
    @Deployment(resources = "bpmn/read-delegate-async.bpmn")
    void aReadThatRunsPastTheParseTimeoutEndsInAnIncidentThatNamesParseTimeout() {
        service = new SpreadsheetService(
                settings(1000, 2),
                java.util.concurrent.Executors.newCachedThreadPool(r -> {
                    Thread thread = new Thread(r, "test-parse");
                    thread.setDaemon(true);
                    return thread;
                }),
                blockUntilInterrupted());
        DELEGATE.set(new SpreadsheetDelegate(service));

        Incident incident = failThreeTimes(startAsync(), "parse-timeout");

        assertThat(incident.getIncidentMessage())
                .contains("took longer than the parse timeout of 1000 ms, waiting for a slot included (parse-timeout)");
    }

    @Test
    @Deployment(resources = "bpmn/read-delegate-async.bpmn")
    void aCallWithoutAFreeSlotEndsInAnIncidentThatNamesMaxConcurrentParses() throws Exception {
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Runnable step = () -> {
            if (calls.incrementAndGet() == 1) {
                holding.countDown();
                // ignores the cancellation of the timeout, so the slot stays held for the whole test
                while (release.getCount() > 0) {
                    try {
                        release.await(60, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        // ignored on purpose: a read that cannot be stopped
                    }
                }
            }
        };
        service = new SpreadsheetService(
                settings(1000, 1),
                java.util.concurrent.Executors.newCachedThreadPool(r -> {
                    Thread thread = new Thread(r, "test-parse");
                    thread.setDaemon(true);
                    return thread;
                }),
                step);
        DELEGATE.set(new SpreadsheetDelegate(service));
        // the only slot is held by a read of the test for the whole time of the three attempts
        Thread holder = new Thread(
                () -> {
                    try {
                        service.read(SheetFilesBytes.csv(), SpreadsheetService.ReadRequest.of(Format.CSV));
                    } catch (SpreadsheetOperationException e) {
                        // the holder itself runs into the parse timeout
                    }
                },
                "slot-holder");
        holder.setDaemon(true);
        holder.start();
        assertThat(holding.await(5, TimeUnit.SECONDS)).isTrue();
        try {
            Incident incident = failThreeTimes(startAsync(), "max-concurrent-parses");

            assertThat(incident.getIncidentMessage())
                    .contains("No parse slot became free within 1000 ms: 1 parses are running (max-concurrent-parses)");
        } finally {
            release.countDown();
            holder.join(5000);
        }
    }

    /** A small CSV. */
    private static final class SheetFilesBytes {
        static byte[] csv() {
            return io.github.kthoms.operaton.connector.spreadsheet.SheetFiles.utf8("a,b\n1,2\n");
        }
    }
}
