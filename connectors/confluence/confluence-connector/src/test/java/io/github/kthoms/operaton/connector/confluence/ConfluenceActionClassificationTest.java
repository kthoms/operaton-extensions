/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing Confluence decides which delegate call is refused before it is made when the
 * engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test until
 * someone decides which side it is on.
 */
class ConfluenceActionClassificationTest {

    private static final Map<ConfluenceAction, Boolean> CHANGES = new EnumMap<>(ConfluenceAction.class);

    static {
        CHANGES.put(ConfluenceAction.CREATE_PAGE, true);
        CHANGES.put(ConfluenceAction.GET_PAGE, false);
        CHANGES.put(ConfluenceAction.UPDATE_PAGE, true);
        CHANGES.put(ConfluenceAction.SEARCH, false);
        CHANGES.put(ConfluenceAction.ADD_ATTACHMENT, true);
        CHANGES.put(ConfluenceAction.ADD_COMMENT, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(ConfluenceAction.values());
    }

    @ParameterizedTest
    @EnumSource(ConfluenceAction.class)
    void anOperationChangesConfluenceExactlyWhenTheTableSaysSo(ConfluenceAction action) {
        assertThat(action.changesConfluence()).as(action.id()).isEqualTo(CHANGES.get(action));
    }
}
