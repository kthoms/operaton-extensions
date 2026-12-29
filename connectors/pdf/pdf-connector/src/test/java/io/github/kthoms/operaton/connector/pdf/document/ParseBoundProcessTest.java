/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.pdf.EngineSupport;
import io.github.kthoms.operaton.connector.pdf.PdfConnectorPlugin;
import io.github.kthoms.operaton.connector.pdf.template.TemplateRegistry;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * The parse bound reaches the engine: a task that runs into the parse timeout or finds no free parse slot fails its
 * job and ends in an incident whose message names the setting. The slow step is a probe in the service (a plugin
 * subclass in this package hands the engine a service with it), the parse behind it is the real PDFBox one.
 */
class ParseBoundProcessTest {

    private static final long TIMEOUT_MILLIS = 1_000;

    private static final AtomicReference<Runnable> PROBE = new AtomicReference<>(() -> {});
    private static final ExecutorService THREADS = Executors.newCachedThreadPool(r -> {
        Thread thread = new Thread(r, "test-pdf-parse");
        thread.setDaemon(true);
        return thread;
    });

    private static final PdfService SERVICE = new PdfService(
            new PdfService.Settings(
                    PageSize.A4,
                    20,
                    false,
                    FontConfig.builtIn(),
                    50L << 20,
                    500,
                    50,
                    100L << 20,
                    10_000_000,
                    5_000_000,
                    TIMEOUT_MILLIS,
                    1),
            TemplateRegistry.empty(),
            THREADS,
            () -> PROBE.get().run());

    /** A plugin whose service is the probed one. */
    private static final class ProbedPlugin extends PdfConnectorPlugin {
        @Override
        public synchronized PdfService getService() {
            return SERVICE;
        }
    }

    private static final PdfConnectorPlugin PLUGIN = new ProbedPlugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void freeTheSlot() {
        release.countDown();
        PROBE.set(() -> {});
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> SERVICE.availableParseSlots() == 1);
    }

    private static byte[] pdf() {
        return PdfService.withDefaults()
                .generate("<p>bounded</p>", null, Map.of(), null, null, null, null)
                .bytes();
    }

    private String failThreeTimes() {
        ProcessInstance instance = engine.getRuntimeService()
                .startProcessInstanceByKey(
                        "extract-connector-async",
                        Variables.createVariables()
                                .putValueTyped(
                                        "pdf",
                                        Variables.fileValue("a.pdf").file(pdf()).create()));
        String jobId = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult()
                .getId();
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .hasMessageContaining("Connector 'pdf' failed");
        }
        var incidents = engine.getRuntimeService()
                .createIncidentQuery()
                .processInstanceId(instance.getId())
                .list();
        assertThat(incidents).hasSize(1);
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .jobId(jobId)
                        .singleResult()
                        .getRetries())
                .isZero();
        return incidents.get(0).getIncidentMessage();
    }

    @Test
    @Deployment(resources = "bpmn/extract-connector-async.bpmn")
    void aParseThatRunsPastTheTimeoutFailsTheJobAndCreatesAnIncidentNamingParseTimeout() {
        PROBE.set(() -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        assertThat(failThreeTimes())
                .contains("took longer than the parse timeout of 1000 ms")
                .contains("(parse-timeout)");
    }

    @Test
    @Deployment(resources = "bpmn/extract-connector-async.bpmn")
    void aCallWithoutAFreeSlotFailsTheJobAndCreatesAnIncidentNamingMaxConcurrentParses() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        PROBE.set(() -> {
            started.countDown();
            while (true) {
                try {
                    release.await();
                    return;
                } catch (InterruptedException ignored) {
                    // a parse that ignores the cancellation keeps its slot
                }
            }
        });
        // holds the only slot: it gives up at the timeout, but its parse does not end
        Thread holder = new Thread(() -> {
            try {
                SERVICE.extractText(pdf(), null, null, null, false);
            } catch (PdfOperationException expected) {
                // the timeout of the holder itself
            }
        });
        holder.setDaemon(true);
        holder.start();
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        holder.join(10_000);

        assertThat(failThreeTimes())
                .contains("No parse slot became free within 1000 ms: 1 parses are running")
                .contains("(max-concurrent-parses)");
    }
}
