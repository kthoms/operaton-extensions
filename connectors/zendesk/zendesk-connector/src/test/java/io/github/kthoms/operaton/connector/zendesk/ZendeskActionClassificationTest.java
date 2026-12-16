/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.zendesk.internal.ZendeskAction;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing Zendesk decides which delegate call is refused before it is made when the
 * engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test until
 * someone decides which side it is on.
 */
class ZendeskActionClassificationTest {

    private static final Map<ZendeskAction, Boolean> CHANGES = new EnumMap<>(ZendeskAction.class);

    static {
        CHANGES.put(ZendeskAction.CREATE_TICKET, true);
        CHANGES.put(ZendeskAction.GET_TICKET, false);
        CHANGES.put(ZendeskAction.UPDATE_TICKET, true);
        CHANGES.put(ZendeskAction.SEARCH_TICKETS, false);
        CHANGES.put(ZendeskAction.ADD_COMMENT, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(ZendeskAction.values());
    }

    @ParameterizedTest
    @EnumSource(ZendeskAction.class)
    void anOperationChangesZendeskExactlyWhenTheTableSaysSo(ZendeskAction action) {
        assertThat(action.changesZendesk()).as(action.id()).isEqualTo(CHANGES.get(action));
    }
}
