/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * The bound on time and concurrency that every operation runs under (the pattern of the Tika and PDF connectors): the
 * timeout counts the wait for a slot, a slot is returned exactly once on every path, and close() wakes and refuses.
 */
class OperationBoundTest {

    private static BarcodeService.Settings settings(long timeoutMillis, int slots) {
        BarcodeService.Settings d = BarcodeService.Settings.defaults();
        return new BarcodeService.Settings(
                d.defaultImageFormat(),
                d.defaultWidth(),
                d.defaultHeight(),
                d.maxImageWidth(),
                d.maxImageHeight(),
                d.maxImageBytes(),
                d.maxImagePixels(),
                timeoutMillis,
                slots);
    }

    @Test
    void anOperationThatTakesLongerThanTheTimeoutFailsAndKeepsItsSlotUntilItEnds() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        try (BarcodeService service = new BarcodeService(settings(200, 1))) {
            assertThatThrownBy(() -> service.run("decoding", () -> {
                        started.countDown();
                        // a decoder that ignores interrupts: waits for the latch, uninterruptibly
                        boolean interrupted = false;
                        while (release.getCount() > 0) {
                            try {
                                release.await();
                            } catch (InterruptedException e) {
                                interrupted = true;
                            }
                        }
                        return interrupted;
                    }))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage("The decoding took longer than the operation timeout of 200 ms, waiting for a slot"
                            + " included (operation-timeout)");
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            // the abandoned operation still runs: its slot is taken, the next call finds none
            assertThat(service.availableSlots()).isZero();
            assertThatThrownBy(() -> service.run("encoding", () -> "never"))
                    .hasMessage("No operation slot became free within 200 ms: 1 operations are running"
                            + " (max-concurrent-operations)");
            release.countDown();
            await().atMost(Duration.ofSeconds(5)).until(() -> service.availableSlots() == 1);
            assertThat(service.run("encoding", () -> "done")).isEqualTo("done");
        }
    }

    @Test
    void aCallThatGivesUpBeforeItsTaskStartedReturnsTheSlotAndTheTaskNeverRuns() throws Exception {
        // an executor whose single thread is busy: the submitted task waits in the queue past the timeout
        ExecutorService busy = Executors.newSingleThreadExecutor();
        CountDownLatch blocker = new CountDownLatch(1);
        busy.submit(() -> {
            blocker.await();
            return null;
        });
        AtomicBoolean ran = new AtomicBoolean();
        try (BarcodeService service = new BarcodeService(settings(200, 2), busy)) {
            assertThatThrownBy(() -> service.run("encoding", () -> {
                        ran.set(true);
                        return "late";
                    }))
                    .hasMessageContaining("took longer than the operation timeout of 200 ms");
            assertThat(service.availableSlots()).isEqualTo(2);
            blocker.countDown();
            // the queued task gets the thread now and must refuse to run (see the claim flag)
            await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(2)).until(() -> !ran.get());
        } finally {
            busy.shutdownNow();
        }
    }

    @Test
    void aFailingOperationReturnsItsSlotAndAnErrorKeepsItsMeaning() {
        try (BarcodeService service = new BarcodeService(settings(5_000, 1))) {
            assertThatThrownBy(() -> service.run("decoding", () -> {
                        throw new IllegalStateException("secret image bytes");
                    }))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage("The decoding failed (IllegalStateException)")
                    .satisfies(e -> assertThat(e.getCause().getMessage()).isEqualTo("java.lang.IllegalStateException"));
            assertThat(service.availableSlots()).isEqualTo(1);
            assertThatThrownBy(() -> service.run("decoding", () -> {
                        throw new OutOfMemoryError("Java heap space");
                    }))
                    .isInstanceOf(BarcodeConnectorException.class)
                    .hasMessage("The decoding ran out of heap: lower max-image-pixels, max-image-width/height or"
                            + " max-concurrent-operations");
            assertThatThrownBy(() -> service.run("decoding", () -> {
                        throw new StackOverflowError();
                    }))
                    .hasMessage("The decoding ran out of stack");
            assertThatThrownBy(() -> service.run("decoding", () -> {
                        throw new LinkageError("broken class path");
                    }))
                    .isInstanceOf(LinkageError.class);
            assertThat(service.availableSlots()).isEqualTo(1);
        }
    }

    @Test
    void closeWakesTheCallersWaitingForASlotAndRefusesEveryLaterCall() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        BarcodeService service = new BarcodeService(settings(10_000, 1));
        ExecutorService callers = Executors.newFixedThreadPool(2);
        try {
            Future<?> holder = callers.submit(() -> service.run("decoding", () -> {
                release.await();
                return null;
            }));
            await().atMost(Duration.ofSeconds(5)).until(() -> service.availableSlots() == 0);
            Future<?> waiter = callers.submit(() -> service.run("encoding", () -> "never"));
            long start = System.nanoTime();
            service.close();
            assertThatThrownBy(() -> waiter.get(5, TimeUnit.SECONDS))
                    .hasRootCauseInstanceOf(BarcodeConnectorException.class)
                    .hasMessageContaining("The barcode service is closed");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            service.close();
            assertThatThrownBy(() -> service.encode(BarcodeService.EncodeRequest.of(BarcodeType.QR_CODE, "1")))
                    .hasMessage("The barcode service is closed");
            assertThatThrownBy(() -> service.decode(new byte[] {1}, null, false))
                    .hasMessage("The barcode service is closed");
            release.countDown();
            holder.cancel(true);
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void aHugeTimeoutDoesNotOverflowTheDeadline() {
        try (BarcodeService service = new BarcodeService(settings(Long.MAX_VALUE, 1))) {
            assertThat(service.run("encoding", () -> "ok")).isEqualTo("ok");
        }
    }
}
