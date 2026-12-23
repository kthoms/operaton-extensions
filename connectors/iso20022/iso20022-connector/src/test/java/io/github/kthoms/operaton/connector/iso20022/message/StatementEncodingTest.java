/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import static io.github.kthoms.operaton.connector.iso20022.Samples.fixture;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Non-UTF-8 statements and a transaction whose direction differs from its entry's. */
class StatementEncodingTest {

    private final Iso20022Service service = Iso20022Service.withDefaults();

    @Test
    void aLatin1StatementKeepsItsUmlauts() {
        String xml = new String(fixture("camt053-month-end.xml"), StandardCharsets.UTF_8)
                .replace("encoding=\"UTF-8\"", "encoding=\"ISO-8859-1\"")
                .replace("Alpina Werkzeuge GmbH", "Alpina K\u00fcchen GmbH");

        Iso20022Service.Report report = service.readStatement(xml.getBytes(StandardCharsets.ISO_8859_1));

        assertThat(report.entries()).extracting(e -> e.get("counterpartyName")).contains("Alpina K\u00fcchen GmbH");
    }

    @Test
    void aTransactionDirectionWinsOverItsEntry() {
        String xml = new String(fixture("camt054-notification.xml"), StandardCharsets.UTF_8);
        xml = xml.replaceFirst(
                "(<Refs><EndToEndId>DD-2026-0042</EndToEndId><MndtId>MANDATE-0042</MndtId></Refs>)",
                "<CdtDbtInd>DBIT</CdtDbtInd>$1");

        Iso20022Service.Report report = service.readNotification(xml.getBytes(StandardCharsets.UTF_8));

        assertThat(report.entries().get(0)).containsEntry("creditDebit", "DEBIT");
    }
}
