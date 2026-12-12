/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.Range;
import io.lettuce.core.StreamMessage;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/**
 * Against a real Redis: closing the plugin runs the queued commands before the connections close, and the default single sender
 * thread runs them in the order they were committed.
 */
@Deployment(resources = "bpmn/xadd.bpmn")
class AfterCommitDeliveryTest {

    /** The default settings: one sender thread. */
    static final RedisConnectorPlugin PLUGIN = EngineSupport.plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    @Test
    void closeDrainsTheQueuedCommandsInCommitOrder() {
        String stream = RedisServer.key("drain");
        int count = 40;
        for (int i = 0; i < count; i++) {
            engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "xadd",
                            "bk-" + i,
                            Variables.putValue("stream", stream).putValue("orderId", "n-" + i));
        }

        // the commands are still on the sender thread (or queued); closing waits for them, then closes the connections
        PLUGIN.close();

        List<StreamMessage<String, String>> entries = RedisServer.redis().xrange(stream, Range.create("-", "+"));
        assertThat(entries)
                .extracting(entry -> entry.getBody().get("orderId"))
                .containsExactlyElementsOf(
                        IntStream.range(0, count).mapToObj(i -> "n-" + i).toList());
    }
}
