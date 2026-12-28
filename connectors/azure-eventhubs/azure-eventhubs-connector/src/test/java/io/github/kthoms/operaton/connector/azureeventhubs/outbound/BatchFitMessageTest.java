/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.outbound;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** The message of an event that does not fit an empty batch: its sizes and counts, never a value. */
class BatchFitMessageTest {

    @Test
    void theMessageNamesTheDestinationTheSizesAndTheRemedyButNoValue() {
        OutboundMessage event =
                new OutboundMessage("orders", "id-1", "SECRET-BODY", Map.of("k", "SECRET-PROPERTY"), null, null, null);

        String message = MessageSender.doesNotFit(event, event).getMessage();

        assertThat(message)
                .contains("an event for " + event.destination())
                .contains("does not fit into an Event Hubs batch")
                .contains("(" + event.bodyBytes() + " bytes)")
                .contains("its 1 application properties (about " + event.propertiesBytes() + " bytes)")
                .contains("lower max-body-bytes, or send fewer or shorter properties")
                .doesNotContain("SECRET");
    }
}
