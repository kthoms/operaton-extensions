/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ConnectionStringsTest {

    @Test
    void findsTheAccountKeyEvenThoughBase64KeysEndInEqualsSigns() {
        assertThat(ConnectionStrings.hasAccountKey("DefaultEndpointsProtocol=https;AccountName=a;AccountKey=abc==;"))
                .isTrue();
        assertThat(ConnectionStrings.hasAccountKey("accountkey=abc==")).isTrue();
    }

    @Test
    void reportsAMissingOrEmptyAccountKey() {
        assertThat(ConnectionStrings.hasAccountKey("BlobEndpoint=https://a;SharedAccessSignature=sv=1&sig=x"))
                .isFalse();
        assertThat(ConnectionStrings.hasAccountKey("AccountName=a;AccountKey=;"))
                .isFalse();
    }

    @Test
    void extractsTheSasWithoutALeadingQuestionMark() {
        assertThat(ConnectionStrings.sharedAccessSignature("BlobEndpoint=https://a;SharedAccessSignature=?sv=1&sig=x"))
                .isEqualTo("sv=1&sig=x");
        assertThat(ConnectionStrings.sharedAccessSignature("BlobEndpoint=https://a;SharedAccessSignature=sv=1&sig=x"))
                .isEqualTo("sv=1&sig=x");
        assertThat(ConnectionStrings.sharedAccessSignature("AccountName=a;AccountKey=k"))
                .isNull();
    }
}
