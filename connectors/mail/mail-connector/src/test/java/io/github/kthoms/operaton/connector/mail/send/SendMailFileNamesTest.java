/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mail.send;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.mail.MailConnectorException;
import io.github.kthoms.operaton.connector.mail.MailServerSupport;
import io.github.kthoms.operaton.connector.mail.config.MailSettings;
import io.github.kthoms.operaton.connector.mail.config.Security;
import io.github.kthoms.operaton.connector.mail.service.MailService;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.operaton.connect.Connectors;

/** The {@code fileNames} parameter reads the engine host's disk: off by default, confined to a base directory. */
class SendMailFileNamesTest {

    @TempDir
    Path root;

    private MailServerSupport server;
    private SendMailConnector connector;
    private Path base;
    private Path outside;

    @BeforeEach
    void setUp() throws IOException {
        server = new MailServerSupport();
        connector = Connectors.getConnector(SendMailConnector.CONNECTOR_ID);
        base = Files.createDirectories(root.resolve("base"));
        Files.createDirectories(base.resolve("sub"));
        Files.writeString(base.resolve("report.txt"), "inside");
        Files.writeString(base.resolve("sub/nested.txt"), "nested");
        outside = Files.writeString(root.resolve("secret.txt"), "outside");
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private static MailService service(String baseDirectory) {
        return new MailService(MailSettings.builder()
                .smtp("localhost", 3025, Security.NONE, null, null)
                .sender("bpm@localhost")
                .attachmentBaseDirectory(baseDirectory)
                .build());
    }

    private SendMailRequest request(String... names) {
        return connector
                .createRequest()
                .to("test@localhost")
                .subject("x")
                .text("y")
                .fileNames(names);
    }

    private void assertRefused(String baseDirectory, String entry, String fragment, String leaked) {
        assertThatThrownBy(() -> connector.createMessage(service(baseDirectory), request(entry)))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("entry 0 of 'fileNames'")
                .hasMessageContaining(fragment)
                .hasMessageNotContaining(leaked);
    }

    @Test
    void unsetBaseDirectoryRefusesAnyFileNameBeforeSending() {
        assertThatThrownBy(() ->
                        connector.execute(request(base.resolve("report.txt").toString())))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("'fileNames'")
                .hasMessageContaining("mail.attachment.base-directory")
                .hasMessageNotContaining(base.toString());
        assertThatThrownBy(() -> connector.createMessage(service(null), request("report.txt")))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("mail.attachment.base-directory");
        assertThat(server.greenMail().getReceivedMessages()).isEmpty();
    }

    @Test
    void emptyFileNamesNeedNoBaseDirectory() throws Exception {
        MimeMessage message = connector.createMessage(
                service(null), connector.createRequest().to("test@localhost").text("y"));
        assertThat(message).isNotNull();
    }

    @Test
    void filesInsideTheBaseDirectoryAreAttached() throws Exception {
        MimeMessage message = connector.createMessage(
                service(base.toString()),
                request(
                        "report.txt",
                        "sub/nested.txt",
                        base.toRealPath().resolve("report.txt").toString()));
        message.saveChanges();
        MimeMultipart multipart = (MimeMultipart) message.getContent();
        assertThat(multipart.getCount()).isEqualTo(4);
        assertThat(multipart.getBodyPart(1).getFileName()).isEqualTo("report.txt");
        assertThat(multipart.getBodyPart(2).getFileName()).isEqualTo("nested.txt");
    }

    @Test
    void parentTraversalIsRefused() {
        assertRefused(base.toString(), "../secret.txt", "is outside", "secret");
        assertRefused(base.toString(), "sub/../../secret.txt", "is outside", "secret");
    }

    @Test
    void absolutePathOutsideIsRefused() {
        assertRefused(base.toString(), outside.toString(), "is outside", root.toString());
    }

    @Test
    void symlinkEscapingTheBaseIsRefused() throws IOException {
        Files.createSymbolicLink(base.resolve("link.txt"), outside);
        Files.createSymbolicLink(base.resolve("linkdir"), root);
        assertRefused(base.toString(), "link.txt", "symbolic link", root.toString());
        assertRefused(base.toString(), "linkdir/secret.txt", "symbolic link", root.toString());
    }

    @Test
    void missingFilesDirectoriesAndEmptyEntriesAreRefusedWithoutThePath() {
        assertRefused(base.toString(), "nope.txt", "does not exist", base.toString());
        assertRefused(base.toString(), "sub", "not a readable regular file", base.toString());
        assertRefused(base.toString(), " ", "is empty", base.toString());
    }

    @Test
    void aMissingBaseDirectoryIsAConfigurationError() {
        assertThatThrownBy(() ->
                        connector.createMessage(service(root.resolve("absent").toString()), request("a")))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("mail.attachment.base-directory")
                .hasMessageNotContaining(root.toString());
    }

    private MailSettings settings(Path directory) {
        return MailSettings.builder()
                .smtp("localhost", 3025, Security.NONE, null, null)
                .attachmentBaseDirectory(directory.toString())
                .build();
    }

    @Test
    void aFileSwappedForASymlinkAfterTheCheckIsNotRead() throws IOException {
        Path real = base.toRealPath().resolve("report.txt");
        assertThatThrownBy(() -> AttachmentFiles.read(settings(base), java.util.List.of("report.txt"), checked -> {
                    try {
                        Files.delete(checked);
                        Files.createSymbolicLink(checked, outside);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("entry 0 of 'fileNames' cannot be read")
                .hasMessageNotContaining(root.toString())
                .hasMessageNotContaining("secret")
                .hasNoCause();
        assertThat(real).isSymbolicLink();
    }

    @Test
    void aFileThatVanishedAfterTheCheckGivesAMessageWithoutThePath() {
        assertThatThrownBy(() -> AttachmentFiles.read(settings(base), java.util.List.of("report.txt"), checked -> {
                    try {
                        Files.delete(checked);
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                }))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("entry 0 of 'fileNames' cannot be read")
                .hasMessageNotContaining(root.toString())
                .hasNoCause();
    }

    @Test
    void theBaseDirectoryMustNotBeAFilesystemRoot() {
        Path filesystemRoot = base.toAbsolutePath().getRoot();
        assertThatThrownBy(() -> connector.createMessage(service(filesystemRoot.toString()), request("etc/passwd")))
                .isInstanceOf(MailConnectorException.class)
                .hasMessageContaining("filesystem root")
                .hasMessageNotContaining("passwd");
    }

    @Test
    void attachedContentIsReadWhenTheMessageIsBuilt() throws Exception {
        MimeMessage message = connector.createMessage(service(base.toString()), request("report.txt"));
        Files.writeString(base.resolve("report.txt"), "changed afterwards");
        message.saveChanges();
        MimeMultipart multipart = (MimeMultipart) message.getContent();
        assertThat(new String(multipart.getBodyPart(1).getInputStream().readAllBytes()))
                .isEqualTo("inside");
    }
}
