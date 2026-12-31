/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** One service shared by many threads, as the connectors share it across every process instance. */
class ConcurrencyTest {

    private static final int THREADS = 16;
    private static final int ROUNDS = 25;

    @Test
    void parallelEncodeAndDecodeKeepEveryResultIsolated() throws Exception {
        BarcodeService.Settings settings = BarcodeService.Settings.defaults();
        ExecutorService callers = Executors.newFixedThreadPool(THREADS);
        try (BarcodeService service = new BarcodeService(settings)) {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> results = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                int thread = t;
                results.add(callers.submit(() -> {
                    start.await();
                    int matches = 0;
                    for (int i = 0; i < ROUNDS; i++) {
                        String content = "T" + thread + "-" + i;
                        BarcodeType type = (i % 2 == 0) ? BarcodeType.QR_CODE : BarcodeType.CODE_128;
                        BarcodeService.EncodedImage image = service.encode(new BarcodeService.EncodeRequest(
                                type, content, ImageFormat.PNG, 300, 300, null, null, false));
                        BarcodeService.Decoded decoded = service.decode(image.bytes(), List.of(type), false);
                        if (decoded.found() && content.equals(decoded.text()) && decoded.type() == type) {
                            matches++;
                        }
                    }
                    return matches;
                }));
            }
            start.countDown();
            int total = 0;
            for (Future<Integer> result : results) {
                total += result.get(120, TimeUnit.SECONDS);
            }
            assertThat(total).isEqualTo(THREADS * ROUNDS);
            await().atMost(java.time.Duration.ofSeconds(5))
                    .until(() -> service.availableSlots() == settings.maxConcurrentOperations());
        } finally {
            callers.shutdownNow();
        }
    }
}
