/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.message;

import static io.github.kthoms.operaton.connector.edi.Samples.ORDERS;
import static io.github.kthoms.operaton.connector.edi.Samples.PURCHASE_ORDER;
import static io.github.kthoms.operaton.connector.edi.Samples.bytes;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** One {@link EdiService} instance serves every thread of an engine: parse, write and acknowledge concurrently. */
class ConcurrencyTest {

    private static final int THREADS = 8;
    private static final int ROUNDS = 40;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 24, 9, 15);

    @Test
    void severalThreadsParseWriteAndAcknowledgeOnOneInstanceWithTheResultsOfASingleThread() throws Exception {
        EdiService service = EdiService.withDefaults();
        String expectedOrdersAck = new String(
                service.acknowledge(bytes(ORDERS), StandardCharsets.UTF_8, null, true, "1", AT)
                        .document(),
                StandardCharsets.UTF_8);
        String expectedPoAck = new String(
                service.acknowledge(bytes(PURCHASE_ORDER), StandardCharsets.UTF_8, null, true, "2", AT)
                        .document(),
                StandardCharsets.UTF_8);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                boolean edifact = t % 2 == 0;
                Callable<Integer> work = () -> {
                    start.await();
                    int done = 0;
                    for (int i = 0; i < ROUNDS; i++) {
                        String document = edifact ? ORDERS : PURCHASE_ORDER;
                        EdiService.Parsed parsed =
                                service.parse(bytes(document), StandardCharsets.UTF_8, null, true, true);
                        assertThat(parsed.report().valid()).isTrue();
                        assertThat(parsed.interchanges()).hasSize(1);
                        Map<String, Object> interchange = parsed.interchanges().get(0);
                        assertThat(interchange.get("controlNumber")).isEqualTo(edifact ? "IC-1001" : "000000905");
                        byte[] written = service.write(List.of(interchange), StandardCharsets.UTF_8, null)
                                .document();
                        assertThat(new String(written, StandardCharsets.UTF_8)).isEqualTo(document);
                        String ack = new String(
                                service.acknowledge(
                                                bytes(document),
                                                StandardCharsets.UTF_8,
                                                null,
                                                true,
                                                edifact ? "1" : "2",
                                                AT)
                                        .document(),
                                StandardCharsets.UTF_8);
                        assertThat(ack).isEqualTo(edifact ? expectedOrdersAck : expectedPoAck);
                        done++;
                    }
                    return done;
                };
                futures.add(pool.submit(work));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                // a failure in a worker is rethrown here, with its assertion message
                assertThat(future.get(60, TimeUnit.SECONDS)).isEqualTo(ROUNDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
