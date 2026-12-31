/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.kthoms.operaton.connector.archive.Fixtures;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The parse timeout and the bounded number of concurrent operations. */
class ArchiveSlotTest {

    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch started = new CountDownLatch(1);
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final ExecutorService callers = Executors.newCachedThreadPool();
    private final byte[] zip = Fixtures.zip("a.txt", Fixtures.text("a"));

    @AfterEach
    void stop() {
        release.countDown();
        callers.shutdownNow();
        workers.shutdownNow();
    }

    /** A service whose operations block in their probe until {@link #release} opens; the probe ignores interrupts. */
    private ArchiveService blocking(long timeoutMillis, int slots) {
        ArchiveSettings settings = new ArchiveSettings(1_000_000, 10, 1_000_000, 1_000_000, 100, timeoutMillis, slots);
        return new ArchiveService(settings, workers, () -> {
            started.countDown();
            boolean interrupted = false;
            while (true) {
                try {
                    if (release.await(10, TimeUnit.SECONDS)) {
                        break;
                    }
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        });
    }

    @Test
    void anOperationOverTheParseTimeoutFailsNamingTheProperty() {
        try (ArchiveService service = blocking(200, 1)) {
            assertThatThrownBy(() -> service.list(zip, null, "data"))
                    .isInstanceOf(ArchiveConnectorException.class)
                    .hasMessage("The archive listing took longer than the parse timeout of 200 ms, waiting for a slot"
                            + " included (parse-timeout)");
            // the operation ignored the cancellation in its probe: it keeps its slot until it ends
            assertThat(service.availableSlots()).isZero();
            release.countDown();
            await().atMost(Duration.ofSeconds(10)).until(() -> service.availableSlots() == 1);
        }
    }

    @Test
    void aCallWaitsForASlotOnlyUntilTheTimeout() throws Exception {
        try (ArchiveService service = blocking(500, 1)) {
            CompletableFuture<Listing> first =
                    CompletableFuture.supplyAsync(() -> service.list(zip, null, "data"), callers);
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> service.extract(zip, null, "data"))
                    .hasMessage("No archive slot became free within 500 ms: 1 operations are running"
                            + " (max-concurrent-parses)");
            // the first call started before the second waited its 500 ms, so it is past the same timeout too
            await().atMost(Duration.ofSeconds(10)).until(first::isDone);
            assertThatThrownBy(first::join)
                    .hasRootCauseMessage("The archive listing took longer than the parse timeout of 500 ms,"
                            + " waiting for a slot included (parse-timeout)");
            release.countDown();
        }
    }

    @Test
    void closingWakesTheCallersThatWaitForASlot() throws Exception {
        ArchiveService service = blocking(30_000, 1);
        CompletableFuture.runAsync(() -> service.list(zip, null, "data"), callers);
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        AtomicReference<Throwable> waiting = new AtomicReference<>();
        CompletableFuture<Void> second = CompletableFuture.runAsync(
                () -> {
                    try {
                        service.list(zip, null, "data");
                    } catch (RuntimeException e) {
                        waiting.set(e);
                    }
                },
                callers);
        await().atMost(Duration.ofSeconds(10)).until(() -> service.availableSlots() == 0);

        service.close();

        await().atMost(Duration.ofSeconds(5)).until(second::isDone);
        assertThat(waiting.get())
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("The archive service is closed");
    }

    @Test
    void anInterruptedWorkerStopsAtTheNextCancellationCheck() {
        ArchiveService service = new ArchiveService(
                ArchiveSettings.defaults(),
                workers,
                () -> Thread.currentThread().interrupt());
        try (service) {
            assertThatThrownBy(() -> service.list(zip, null, "data"))
                    .hasMessage(
                            "The archive operation was cancelled (parse-timeout elapsed or the call was interrupted)");
            assertThat(service.availableSlots()).isEqualTo(ArchiveSettings.DEFAULT_MAX_CONCURRENT_PARSES);
        }
    }

    @Test
    void aWorkerThatRunsOutOfStackFailsTheCallLikeALimit() {
        ArchiveService service = new ArchiveService(ArchiveSettings.defaults(), workers, () -> {
            throw new StackOverflowError("deep");
        });
        try (service) {
            assertThatThrownBy(() -> service.extract(zip, null, "data"))
                    .isInstanceOf(ArchiveConnectorException.class)
                    .hasMessage(
                            "The archive extraction ran out of stack: lower max-total-size or max-concurrent-parses")
                    .hasCauseInstanceOf(ArchiveConnectorException.LibraryFailure.class);
        }
    }
}
