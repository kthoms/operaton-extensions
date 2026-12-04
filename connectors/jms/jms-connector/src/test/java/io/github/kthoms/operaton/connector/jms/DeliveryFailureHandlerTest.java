/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jms;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.jms.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.jms.publisher.JmsDeliveryException;
import io.github.kthoms.operaton.connector.jms.publisher.OutboundMessage;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class DeliveryFailureHandlerTest {

    private static String logged(OutboundMessage message) {
        Logger logger = (Logger) LoggerFactory.getLogger(DeliveryFailureHandler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            DeliveryFailureHandler.logging().onFailure(message, new JmsDeliveryException("broker down"));
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.get(0).getLevel()).isEqualTo(Level.ERROR);
        return appender.list.get(0).getFormattedMessage();
    }

    @Test
    void textBodyIsLoggedAsItsLengthNeverItsContent() {
        String line =
                logged(OutboundMessage.builder("orders").text("s3cr3t-body").build());

        assertThat(line)
                .contains("queue 'orders'")
                .contains("body 11 chars")
                .contains("0 properties")
                .doesNotContain("s3cr3t");
    }

    @Test
    void bytesAndMapBodiesAreLoggedAsTheirSizes() {
        assertThat(logged(
                        OutboundMessage.builder("q").bytes(new byte[] {1, 2, 3}).build()))
                .contains("body 3 bytes");
        assertThat(logged(OutboundMessage.builder("q")
                        .map(Map.of("a", "s3cr3t", "b", 2))
                        .build()))
                .contains("body 2 entries")
                .doesNotContain("s3cr3t");
    }
}
