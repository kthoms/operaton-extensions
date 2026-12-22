/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.poifs.crypt.EncryptionInfo;
import org.apache.poi.poifs.crypt.EncryptionMode;
import org.apache.poi.poifs.crypt.Encryptor;
import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.IdentityLink;
import org.operaton.bpm.engine.task.IdentityLinkType;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The document intake process end to end against PostgreSQL: detect, read, classify, route. */
@SpringBootTest
@Testcontainers
class DocumentIntakeIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    private static FileValue file(String name, String mimeType, byte[] content) {
        return Variables.fileValue(name).mimeType(mimeType).file(content).create();
    }

    private static byte[] eml(String subject, String body) {
        return ("From: Dora Debitor <dora@example.com>\r\nTo: mailroom@example.org\r\nSubject: " + subject
                        + "\r\nDate: Wed, 04 Mar 2026 05:06:07 +0000\r\nMIME-Version: 1.0\r\n"
                        + "Content-Type: text/plain; charset=UTF-8\r\n\r\n" + body + "\r\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] docx(String title, String... paragraphs) throws IOException {
        try (XWPFDocument document = new XWPFDocument();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.getProperties().getCoreProperties().setTitle(title);
            for (String paragraph : paragraphs) {
                document.createParagraph().createRun().setText(paragraph);
            }
            document.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] html(String title, String body) {
        return ("<!DOCTYPE html><html><head><meta charset=\"UTF-8\"><title>" + title + "</title></head><body>" + body
                        + "</body></html>")
                .getBytes(StandardCharsets.UTF_8);
    }

    private Task waitingTask(ProcessInstance instance) {
        return taskService.createTaskQuery().processInstanceId(instance.getId()).singleResult();
    }

    private Set<String> candidateGroups(Task task) {
        return taskService.getIdentityLinksForTask(task.getId()).stream()
                .filter(link -> IdentityLinkType.CANDIDATE.equals(link.getType()))
                .map(IdentityLink::getGroupId)
                .collect(Collectors.toSet());
    }

    private void completeAndAssertEnded(ProcessInstance instance, Task task, String endEvent) {
        taskService.complete(task.getId());
        assertThat(historyService
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId(endEvent)
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void anInvoiceMailIsRoutedToAccounting() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "document-intake",
                Variables.putValue(
                        "document",
                        file(
                                "invoice-4711.eml",
                                "message/rfc822",
                                eml(
                                        "Invoice 4711",
                                        "Please find invoice 4711 for the consulting hours of February."))));

        assertThat(runtimeService.getVariable(instance.getId(), "mediaType")).isEqualTo("message/rfc822");
        assertThat(runtimeService.getVariable(instance.getId(), "readable")).isEqualTo(true);
        assertThat(runtimeService.getVariable(instance.getId(), "text"))
                .isEqualTo("Please find invoice 4711 for the consulting hours of February.");
        assertThat(runtimeService.getVariable(instance.getId(), "textTruncated"))
                .isEqualTo(false);
        assertThat(runtimeService.getVariable(instance.getId(), "language")).isEqualTo("en");
        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) runtimeService.getVariable(instance.getId(), "metadata");
        assertThat(metadata)
                .containsEntry("dc:title", "Invoice 4711")
                .containsEntry("Message:From-Email", "dora@example.com")
                .containsEntry("dcterms:created", "2026-03-04T05:06:07Z");

        Task task = waitingTask(instance);
        assertThat(task.getName()).isEqualTo("Book invoice");
        assertThat(candidateGroups(task)).containsExactly("accounting");
        completeAndAssertEnded(instance, task, "documentRouted");
    }

    @Test
    void aGermanInvoiceInAWordDocumentIsRecognisedAndRoutedToAccounting() throws IOException {
        byte[] rechnung = docx(
                "Rechnung 4712",
                "Sehr geehrte Damen und Herren, anbei erhalten Sie die Rechnung 4712 für die Beratung im"
                        + " Februar. Bitte überweisen Sie den Betrag innerhalb von dreissig Tagen.");

        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "document-intake",
                Variables.putValue(
                        "document",
                        file(
                                "rechnung-4712.docx",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                rechnung)));

        assertThat(runtimeService.getVariable(instance.getId(), "mediaType"))
                .isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        assertThat(runtimeService.getVariable(instance.getId(), "language")).isEqualTo("de");
        assertThat(waitingTask(instance).getName()).isEqualTo("Book invoice");
        completeAndAssertEnded(instance, waitingTask(instance), "documentRouted");
    }

    @Test
    void aContractPageIsRoutedToLegal() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "document-intake",
                Variables.putValue(
                        "document",
                        file(
                                "contract-draft.html",
                                "text/html",
                                html(
                                        "Service contract, draft 3",
                                        "<h1>Service contract</h1><p>This contract is made between the supplier and"
                                                + " the customer for the delivery of document services.</p>"))));

        assertThat(runtimeService.getVariable(instance.getId(), "mediaType")).isEqualTo("text/html");
        Task task = waitingTask(instance);
        assertThat(task.getName()).isEqualTo("Review contract");
        assertThat(candidateGroups(task)).containsExactly("legal");
        completeAndAssertEnded(instance, task, "documentRouted");
    }

    @Test
    void aDocumentThatIsNeitherAnInvoiceNorAContractIsSortedByTheMailroom() {
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "document-intake",
                Variables.putValue(
                        "document",
                        file(
                                "newsletter.html",
                                "text/html",
                                html("Newsletter", "<p>Our office is closed between Christmas and New Year.</p>"))));

        Task task = waitingTask(instance);
        assertThat(task.getName()).isEqualTo("Sort document");
        assertThat(candidateGroups(task)).containsExactly("mailroom");
        completeAndAssertEnded(instance, task, "documentRouted");
    }

    @Test
    void aLongDocumentIsCutAtTheRoutingLimitAndSaysSo() {
        String body = "<p>" + "This contract is long. ".repeat(200) + "</p>";

        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "document-intake", Variables.putValue("document", file("long.html", "text/html", html("Long", body))));

        String text = (String) runtimeService.getVariable(instance.getId(), "text");
        // 65 sentences of 23 characters, then "This" and a space: the space is the 1500th character and, being
        // trailing whitespace, is not part of the stripped text
        assertThat(text).hasSize(1499).endsWith("long. This");
        assertThat(runtimeService.getVariable(instance.getId(), "textTruncated"))
                .isEqualTo(true);
        assertThat(waitingTask(instance).getName()).isEqualTo("Review contract");
    }

    @Test
    void anImageGoesToManualReviewWithoutBeingRead() {
        byte[] png = {
            (byte) 0x89,
            'P',
            'N',
            'G',
            0x0D,
            0x0A,
            0x1A,
            0x0A,
            0,
            0,
            0,
            0x0D,
            'I',
            'H',
            'D',
            'R',
            0,
            0,
            0,
            1,
            0,
            0,
            0,
            1,
            8,
            6,
            0,
            0,
            0
        };

        ProcessInstance instance = runtimeService.startProcessInstanceByKey(
                "document-intake", Variables.putValue("document", file("scan.png", "image/png", png)));

        assertThat(runtimeService.getVariable(instance.getId(), "mediaType")).isEqualTo("image/png");
        assertThat(runtimeService.getVariable(instance.getId(), "readable")).isEqualTo(false);
        assertThat(runtimeService.getVariable(instance.getId(), "text")).isNull();
        Task task = waitingTask(instance);
        assertThat(task.getName()).isEqualTo("Review unreadable document");
        completeAndAssertEnded(instance, task, "documentReviewed");
    }

    @Test
    void anEncryptedDocumentFailsLoudlyAndLeavesNoInstance() throws IOException {
        byte[] encrypted = encrypted();

        assertThatThrownBy(() -> runtimeService.startProcessInstanceByKey(
                        "document-intake",
                        "encrypted-1",
                        Variables.putValue("document", file("secret.docx", "application/octet-stream", encrypted))))
                .hasMessageContaining("'document' is encrypted and the 'password' parameter is missing or wrong");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("encrypted-1")
                        .count())
                .isZero();
    }

    private static byte[] encrypted() throws IOException {
        try (POIFSFileSystem fs = new POIFSFileSystem();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Encryptor encryptor = new EncryptionInfo(EncryptionMode.agile).getEncryptor();
            encryptor.confirmPassword("throwaway-example-value");
            try (OPCPackage opc = OPCPackage.open(new ByteArrayInputStream(docx("Secret", "Top secret")));
                    OutputStream os = encryptor.getDataStream(fs)) {
                opc.save(os);
            } catch (InvalidFormatException | GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
            fs.writeFilesystem(out);
            return out.toByteArray();
        }
    }
}
