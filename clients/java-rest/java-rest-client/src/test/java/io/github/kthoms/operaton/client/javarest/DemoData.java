/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import io.github.kthoms.operaton.client.javarest.api.HistoricProcessInstanceApi;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionTimeoutException;

/** Waits until the invoice demo of the engine image has been loaded and has moved the engine's clock (see {@link Engine}). */
final class DemoData {

    private DemoData() {}

    /** Waits until there are historic {@code invoice} instances and their number has not changed for {@code settle}. */
    static void await(ApiClient client, String engine, Duration settle, Duration limit) {
        HistoricProcessInstanceApi history = new HistoricProcessInstanceApi(client);
        long settleNanos = settle.toNanos();
        AtomicInteger last = new AtomicInteger(-1);
        AtomicLong stableSince = new AtomicLong(System.nanoTime());
        try {
            Awaitility.await("the invoice demo data of " + engine)
                    .atMost(limit)
                    .pollInterval(Duration.ofMillis(250))
                    .until(() -> {
                        int count = history.getHistoricProcessInstances(
                                        HistoricProcessInstanceApi.APIGetHistoricProcessInstancesRequest.newBuilder()
                                                .processDefinitionKey("invoice")
                                                .build())
                                .size();
                        if (count != last.getAndSet(count)) {
                            stableSince.set(System.nanoTime());
                        }
                        return count > 0 && System.nanoTime() - stableSince.get() >= settleNanos;
                    });
        } catch (ConditionTimeoutException e) {
            throw new IllegalStateException(
                    engine + " has " + Math.max(last.get(), 0)
                            + " historic invoice instances that did not settle (more than 0, unchanged for " + settle
                            + ") within " + limit
                            + ": the image's demo data is not loaded, and engine times cannot be trusted",
                    e);
        }
    }
}
