/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import static io.github.kthoms.operaton.connector.iso20022.Samples.fixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Hostile statements: external entities, entity expansion, DTDs, nesting, size. Every one is rejected before the
 * message model sees it, with a message that names the problem and quotes nothing from the document.
 */
class HostileXmlTest {

    private static final String NS = "urn:iso:std:iso:20022:tech:xsd:camt.053.001.08";

    private final Iso20022Service service = Iso20022Service.withDefaults();

    private static byte[] utf8(String xml) {
        return xml.getBytes(StandardCharsets.UTF_8);
    }

    private static String statementWith(String prolog, String additionalInfo) {
        return "<?xml version=\"1.0\"?>" + prolog + "<Document xmlns=\"" + NS
                + "\"><BkToCstmrStmt><GrpHdr><MsgId>M1</MsgId></GrpHdr>"
                + "<Stmt><Id>S1</Id><Acct><Id><IBAN>DE89370400440532013000</IBAN></Id></Acct>"
                + "<Ntry><Amt Ccy=\"EUR\">1.00</Amt><CdtDbtInd>CRDT</CdtDbtInd><AddtlNtryInf>" + additionalInfo
                + "</AddtlNtryInf></Ntry></Stmt></BkToCstmrStmt></Document>";
    }

    @Test
    void anExternalEntityThatReadsALocalFileIsRejectedAndTheFileIsNeverRead(@TempDir Path directory)
            throws IOException {
        Path secret = directory.resolve("secret.txt");
        Files.writeString(secret, "TOP-SECRET-VALUE");
        String xml = statementWith("<!DOCTYPE Document [<!ENTITY xxe SYSTEM \"" + secret.toUri() + "\">]>", "&xxe;");

        assertThatThrownBy(() -> service.readStatement(utf8(xml)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageNotContaining("TOP-SECRET-VALUE")
                .hasMessageNotContaining(secret.toString());
    }

    @Test
    void anExternalDtdOnTheNetworkIsRejectedWithoutAConnection() throws IOException {
        try (ServerSocket server = new ServerSocket(0)) {
            server.setSoTimeout(500);
            String xml = statementWith(
                    "<!DOCTYPE Document SYSTEM \"http://127.0.0.1:" + server.getLocalPort() + "/evil.dtd\">", "x");

            assertThatThrownBy(() -> service.readStatement(utf8(xml))).isInstanceOf(Iso20022DataException.class);

            assertThatThrownBy(server::accept).isInstanceOf(SocketTimeoutException.class);
        }
    }

    @Test
    void anExternalParameterEntityIsRejectedWithoutAConnection() throws IOException {
        try (ServerSocket server = new ServerSocket(0)) {
            server.setSoTimeout(500);
            String xml = statementWith(
                    "<!DOCTYPE Document [<!ENTITY % remote SYSTEM \"http://127.0.0.1:" + server.getLocalPort()
                            + "/p.dtd\"> %remote;]>",
                    "x");

            assertThatThrownBy(() -> service.readStatement(utf8(xml))).isInstanceOf(Iso20022DataException.class);

            assertThatThrownBy(server::accept).isInstanceOf(SocketTimeoutException.class);
        }
    }

    @Test
    void aBillionLaughsDocumentIsRejectedQuicklyAndWithoutExpansion() {
        StringBuilder dtd = new StringBuilder("<!DOCTYPE Document [<!ENTITY l0 \"lol\">");
        for (int i = 1; i <= 9; i++) {
            dtd.append("<!ENTITY l").append(i).append(" \"");
            dtd.append(("&l" + (i - 1) + ";").repeat(10)).append("\">");
        }
        dtd.append("]>");
        String xml = statementWith(dtd.toString(), "&l9;");

        long start = System.nanoTime();
        assertThatThrownBy(() -> service.readStatement(utf8(xml)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageNotContaining("lol");
        assertThat((System.nanoTime() - start) / 1_000_000).as("milliseconds").isLessThan(2_000);
    }

    @Test
    void aPlainDoctypeIsRejectedBecauseNoDtdIsAccepted() {
        String xml = statementWith("<!DOCTYPE Document>", "x");

        assertThatThrownBy(() -> service.readStatement(utf8(xml)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageContaining("DOCTYPE");
    }

    @Test
    void anInternalEntityIsRejectedToo() {
        String xml = statementWith("<!DOCTYPE Document [<!ENTITY greeting \"hello\">]>", "&greeting;");

        assertThatThrownBy(() -> service.readStatement(utf8(xml))).isInstanceOf(Iso20022DataException.class);
    }

    @Test
    void anUndeclaredEntityReferenceIsRejected() {
        assertThatThrownBy(() -> service.readStatement(utf8(statementWith("", "&nothing;"))))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message contains an entity reference");
    }

    @Test
    void theDoctypeInUtf16IsRejectedToo(@TempDir Path directory) throws IOException {
        Path secret = directory.resolve("secret.txt");
        Files.writeString(secret, "TOP-SECRET-VALUE");
        String xml = statementWith("<!DOCTYPE Document [<!ENTITY xxe SYSTEM \"" + secret.toUri() + "\">]>", "&xxe;")
                .replace("<?xml version=\"1.0\"?>", "<?xml version=\"1.0\" encoding=\"UTF-16\"?>");

        assertThatThrownBy(() -> service.readStatement(xml.getBytes(StandardCharsets.UTF_16)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageNotContaining("TOP-SECRET-VALUE");
    }

    @Test
    void anXIncludeIsNeverExpanded(@TempDir Path directory) throws IOException {
        Path secret = directory.resolve("secret.txt");
        Files.writeString(secret, "TOP-SECRET-VALUE");
        String xml = statementWith(
                "",
                "<xi:include xmlns:xi=\"http://www.w3.org/2001/XInclude\" parse=\"text\" href=\"" + secret.toUri()
                        + "\"/>");

        var entries = service.readStatement(utf8(xml)).entries();

        assertThat(entries.toString()).doesNotContain("TOP-SECRET-VALUE");
    }

    @Test
    void aDoctypeInsideCdataOrACommentIsNotADoctype() {
        String xml = statementWith("", "<![CDATA[<!DOCTYPE x [<!ENTITY a \"b\">]>]]><!-- <!DOCTYPE y> -->");

        var entries = service.readStatement(utf8(xml)).entries();

        assertThat(entries).hasSize(1);
        assertThat(entries.get(0)).containsEntry("additionalInfo", "<!DOCTYPE x [<!ENTITY a \"b\">]>");
    }

    @Test
    void thePredefinedEntitiesAndCharacterReferencesStillWork() {
        var entries = service.readStatement(utf8(statementWith("", "Fish &amp; Chips &#x1F41F; &lt;tag&gt;")))
                .entries();

        assertThat(entries.get(0).get("additionalInfo")).isEqualTo("Fish & Chips \ud83d\udc1f <tag>");
    }

    private static String nested(int depth) {
        // the Document element is level 1
        StringBuilder xml = new StringBuilder("<Document xmlns=\"" + NS + "\">");
        for (int i = 2; i <= depth; i++) {
            xml.append("<a>");
        }
        for (int i = 2; i <= depth; i++) {
            xml.append("</a>");
        }
        return xml.append("</Document>").toString();
    }

    @Test
    void nestingIsLimitedAndExactlyTheLimitPasses() {
        Settings settings = new Settings(1_000_000, 8, 1_000, 100, 100);

        assertThat(SecureXml.scan(utf8(nested(8)), settings).documentNamespace())
                .isEqualTo(NS);
        assertThatThrownBy(() -> SecureXml.scan(utf8(nested(9)), settings))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message nests deeper than the limit of 8 levels (maxXmlDepth)");
        // with the default limit a document 100 levels deep is rejected by the service, not parsed
        assertThatThrownBy(() -> service.readStatement(utf8(nested(100))))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageContaining("maxXmlDepth");
    }

    @Test
    void aDeepDocumentDoesNotOverflowTheStack() {
        assertThatThrownBy(() -> service.readStatement(utf8(nested(50_000))))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessageContaining("maxXmlDepth");
    }

    @Test
    void theNumberOfElementsIsLimitedAndExactlyTheLimitPasses() {
        String xml = "<Document xmlns=\"" + NS + "\">" + "<a/>".repeat(99) + "</Document>";

        assertThat(SecureXml.scan(utf8(xml), new Settings(1_000_000, 8, 100, 100, 100))
                        .documentNamespace())
                .isEqualTo(NS);
        assertThatThrownBy(() -> SecureXml.scan(utf8(xml), new Settings(1_000_000, 8, 99, 100, 100)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message has more elements than the limit of 99 (maxXmlElements)");
    }

    @Test
    void theSizeIsLimitedByTheByteAndExactlyTheLimitPasses() {
        byte[] message = fixture("camt053-month-end.xml");

        Iso20022Service exact = new Iso20022Service(new Settings(message.length, 32, 100_000, 100, 100));
        assertThat(exact.readStatement(message).entries()).hasSize(6);

        Iso20022Service oneShort = new Iso20022Service(new Settings(message.length - 1, 32, 100_000, 100, 100));
        assertThatThrownBy(() -> oneShort.readStatement(message))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message is larger than the limit of %d bytes (maxDocumentBytes)"
                        .formatted(message.length - 1));
    }

    @Test
    void aMessageWithoutADocumentElementIsRejected() {
        assertThatThrownBy(() -> service.readStatement(utf8("<Other xmlns=\"" + NS + "\"/>")))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message has no 'Document' element");
    }

    private static String statementWithEntries(String entries) {
        return "<Document xmlns=\"" + NS + "\"><BkToCstmrStmt><GrpHdr><MsgId>M1</MsgId></GrpHdr><Stmt><Id>S1</Id>"
                + entries + "</Stmt></BkToCstmrStmt></Document>";
    }

    @Test
    void moreEmptyEntryElementsThanTheLimitAreRefusedByThePreScanBeforeUnmarshalling() {
        Settings settings = new Settings(1_000_000, 8, 1_000_000, 1_000, 100);
        String over = statementWithEntries("<Ntry/>".repeat(1_001));

        // the scan itself throws, so the model (which would be handed the text next) is never reached
        assertThatThrownBy(() -> SecureXml.scan(utf8(over), settings))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message has more Ntry elements than the limit of 1000 (maxEntries)");
        // through the service the same message comes out: the post-unmarshalling check words its message differently
        assertThatThrownBy(() -> new Iso20022Service(settings).readStatement(utf8(over)))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message has more Ntry elements than the limit of 1000 (maxEntries)");
        assertThat(SecureXml.scan(utf8(statementWithEntries("<Ntry/>".repeat(1_000))), settings)
                        .documentNamespace())
                .isEqualTo(NS);
    }

    @Test
    void moreTransactionElementsThanTheLimitAreRefusedByThePreScanAndExactlyTheLimitPasses() {
        Settings settings = new Settings(1_000_000, 8, 1_000_000, 50, 100);
        String over = statementWithEntries("<Ntry><NtryDtls>" + "<TxDtls/>".repeat(51) + "</NtryDtls></Ntry>");

        assertThatThrownBy(() -> SecureXml.scan(utf8(over), settings))
                .isInstanceOf(Iso20022DataException.class)
                .hasMessage("The message has more TxDtls elements than the limit of 50 (maxEntries)");
        assertThat(SecureXml.scan(
                                utf8(statementWithEntries(
                                        "<Ntry><NtryDtls>" + "<TxDtls/>".repeat(50) + "</NtryDtls></Ntry>")),
                                settings)
                        .documentNamespace())
                .isEqualTo(NS);
    }
}
