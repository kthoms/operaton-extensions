/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.einvoice.Samples;
import io.github.kthoms.operaton.connector.einvoice.connector.EInvoiceDelegate;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * A parse that runs into its bound fails the job of a service task on a real embedded engine and leaves an incident
 * that names the setting. The service is built here with a probe (a package-private seam) that makes the parse slow
 * or holds the only slot; everything else is the delegate and the engine as in production.
 */
class ParseBoundEngineTest {

    private static final byte[] XML = Samples.fixture("xrechnung-ubl.xml");

    /** When set, a parse holds its slot and ignores the cancellation until the latch is released. */
    private static volatile CountDownLatch hold;

    private static volatile CountDownLatch holderStarted = new CountDownLatch(1);

    /** One slot, 1 s; the first parse holds the slot and ignores the cancellation until the test releases it. */
    private static final EInvoiceService SERVICE = new EInvoiceService(
            new Settings(Settings.DEFAULT_MAX_DOCUMENT_BYTES, 32, 1_000_000, 10_000, 1_000, 1),
            Executors.newCachedThreadPool(r -> {
                Thread thread = new Thread(r, "test-einvoice-parse");
                thread.setDaemon(true);
                return thread;
            }),
            ParseBoundEngineTest::probe);

    private static volatile boolean slowEveryParse;

    private static void probe() {
        if (slowEveryParse) {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return;
        }
        CountDownLatch release = hold;
        if (release != null) {
            holderStarted.countDown();
            while (true) {
                try {
                    release.await();
                    return;
                } catch (InterruptedException ignored) {
                    // a parse that ignores the cancellation, like a hostile document
                }
            }
        }
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .closeEngineAfterAllTests()
            .configurator(configuration -> {
                Map<Object, Object> beans = new HashMap<>();
                beans.put("einvoice", new EInvoiceDelegate(SERVICE));
                configuration.setBeans(beans);
            })
            .build();

    @AfterAll
    static void stop() {
        SERVICE.close();
    }

    private Incident incidentAfterAllRetries(String processKey) {
        engine.getRuntimeService()
                .startProcessInstanceByKey(
                        processKey,
                        Variables.createVariables()
                                .putValueTyped(
                                        "incoming",
                                        Variables.fileValue("x.xml").file(XML).create()));
        for (int i = 0; i < 3; i++) {
            String jobId = engine.getManagementService()
                    .createJobQuery()
                    .singleResult()
                    .getId();
            assertThatThrownBy(() -> engine.getManagementService().executeJob(jobId))
                    .isInstanceOf(RuntimeException.class);
        }
        return engine.getRuntimeService().createIncidentQuery().singleResult();
    }

    @Test
    @Deployment(resources = "bpmn/parse-delegate-async.bpmn")
    void aSlotThatStaysBusyFailsTheJobsAndLeavesAnIncidentNamingMaxConcurrentParses() throws Exception {
        ExecutorService holder = Executors.newSingleThreadExecutor();
        CountDownLatch release = new CountDownLatch(1);
        holderStarted = new CountDownLatch(1);
        hold = release;
        try {
            // the first call takes the only slot and keeps it after its own timeout
            holder.submit(() -> SERVICE.parse(XML));
            assertThat(holderStarted.await(10, TimeUnit.SECONDS)).isTrue();
            Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> SERVICE.availableParseSlots() == 0);

            Incident incident = incidentAfterAllRetries("parse-delegate-async");

            assertThat(incident.getIncidentMessage())
                    .contains("No parse slot became free within 1000 ms")
                    .contains("max-concurrent-parses");
        } finally {
            hold = null;
            release.countDown();
            holder.shutdownNow();
        }
        Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() -> SERVICE.availableParseSlots() == 1);
    }

    @Test
    @Deployment(resources = "bpmn/parse-delegate-async.bpmn")
    void aParseThatRunsOutOfTimeFailsTheJobsAndLeavesAnIncidentNamingParseTimeout() {
        slowEveryParse = true;
        try {
            Incident incident = incidentAfterAllRetries("parse-delegate-async");

            assertThat(incident.getIncidentMessage())
                    .contains("took longer than the parse timeout of 1000 ms")
                    .contains("(parse-timeout)");
        } finally {
            slowEveryParse = false;
        }
    }
}
