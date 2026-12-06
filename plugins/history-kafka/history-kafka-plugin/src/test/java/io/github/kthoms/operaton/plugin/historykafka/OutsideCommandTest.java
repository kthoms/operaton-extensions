/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historykafka;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

/** Without an engine command, Operaton 2.0/2.1 return null and 2.2 throws: the handler fails the same way on all. */
class OutsideCommandTest {

    @Test
    void failsWithTheHandlersOwnExceptionOutsideACommand() {
        MockProducer<String, String> producer = new MockProducer<>(
                true,
                (org.apache.kafka.clients.producer.Partitioner) null,
                new StringSerializer(),
                new StringSerializer());
        KafkaHistoryEventHandler handler = new KafkaHistoryEventHandler(producer, HistoryKafkaOptions.defaults());

        assertThatThrownBy(() -> handler.handleEvents(List.of()))
                .isExactlyInstanceOf(HistoryKafkaException.class)
                .hasMessageContaining("inside an engine command");
    }
}
