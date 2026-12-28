/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.ftp.FtpTestServer.Reaction;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/**
 * An overwriting upload or move never deletes the target before the replacement is in place: every branch of the
 * backup-rename protocol, with the failures injected into a real FTP server (Apache MINA FtpServer) at the exact
 * command, and the result checked on its disk.
 */
class FtpSessionReplaceTest {

    private static final String TARGET = "/data/report.csv";

    @TempDir
    Path root;

    private FtpTestServer ftp;
    private FtpServer server;

    @BeforeEach
    void start() throws Exception {
        ftp = FtpTestServer.plain(root);
        server = new FtpServer("demo", ftp.config());
    }

    @AfterEach
    void stop() {
        server.close();
        ftp.close();
    }

    private Path onDisk(String name) {
        return root.resolve("data").resolve(name);
    }

    private List<String> filesOnDisk() throws Exception {
        try (Stream<Path> files = Files.list(root.resolve("data"))) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    private void seed(String content) {
        try (FtpSession s = server.open()) {
            s.put(TARGET, content.getBytes(), false, true, true);
        }
    }

    private static String stackTrace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    /** A rename is RNFR then RNTO: the interceptor sees the source of the RNTO it judges. */
    private static FtpTestServer.Interceptor refuseRnto(java.util.function.BiPredicate<String, String> when) {
        AtomicReference<String> from = new AtomicReference<>("");
        return (command, argument) -> {
            if (command.equals("RNFR")) {
                from.set(argument);
            }
            return command.equals("RNTO") && when.test(from.get(), argument) ? Reaction.REFUSE : Reaction.PROCEED;
        };
    }

    // ---- put (atomic) ----

    @Test
    void aSuccessfulOverwriteLeavesNeitherATempNorABackupFile() throws Exception {
        seed("old");
        try (FtpSession s = server.open()) {
            s.put(TARGET, "new".getBytes(), false, true, true);
        }
        assertThat(onDisk("report.csv")).hasContent("new");
        assertThat(filesOnDisk()).containsExactly("report.csv");
    }

    @Test
    void whenTheTargetCannotBeMovedAsideNothingChanges() throws Exception {
        seed("old");
        ftp.intercept(refuseRnto((from, to) -> to.endsWith(FtpSession.BACKUP_SUFFIX)));
        try (FtpSession s = server.open()) {
            assertThatThrownBy(() -> s.put(TARGET, "new".getBytes(), false, true, true))
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("reply 550");
            assertThat(s.isUsable())
                    .as("a refusal is a reply, the connection is in sync")
                    .isTrue();
        }
        assertThat(onDisk("report.csv")).hasContent("old");
        assertThat(filesOnDisk()).as("the temporary file is removed").containsExactly("report.csv");
    }

    @Test
    void whenTheNewFileCannotTakeTheTargetTheBackupIsRenamedBack() throws Exception {
        seed("old");
        ftp.intercept(refuseRnto((from, to) -> from.endsWith(FtpSession.TEMP_SUFFIX)));
        try (FtpSession s = server.open()) {
            assertThatThrownBy(() -> s.put(TARGET, "new".getBytes(), false, true, true))
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("reply 550")
                    .hasMessageNotContaining("could not be restored");
        }
        assertThat(onDisk("report.csv")).as("the previous content is back").hasContent("old");
        assertThat(filesOnDisk()).containsExactly("report.csv");
    }

    @Test
    void whenTheRestoreFailsToothePreviousAndTheNewContentAreKeptAndTheErrorSaysSo() throws Exception {
        seed("old");
        // every rename onto the target fails: the new file does not take its place and the backup cannot return
        ftp.intercept(refuseRnto((from, to) -> to.equals(TARGET)));
        try (FtpSession s = server.open()) {
            assertThatThrownBy(() -> s.put(TARGET, "new".getBytes(), false, true, true))
                    .isInstanceOf(FtpConnectorException.class)
                    .satisfies(e -> {
                        assertThat(e.getMessage())
                                .contains("could not be restored")
                                .contains(FtpSession.BACKUP_SUFFIX)
                                .contains(FtpSession.TEMP_SUFFIX)
                                .doesNotContain("report")
                                .doesNotContain(TARGET);
                        assertThat(stackTrace(e)).doesNotContain("refused by the test");
                    });
        }
        List<String> files = filesOnDisk();
        assertThat(files).hasSize(2).noneMatch(name -> name.equals("report.csv"));
        String backup = files.stream()
                .filter(name -> name.endsWith(FtpSession.BACKUP_SUFFIX))
                .findFirst()
                .orElseThrow();
        String temp = files.stream()
                .filter(name -> name.endsWith(FtpSession.TEMP_SUFFIX))
                .findFirst()
                .orElseThrow();
        assertThat(onDisk(backup)).as("the previous content").hasContent("old");
        assertThat(onDisk(temp))
                .as("the new content, the temporary file is not deleted")
                .hasContent("new");
    }

    @Test
    void aDroppedConnectionAfterTheTargetWasMovedAsideKeepsBothContents() throws Exception {
        seed("old");
        ftp.intercept((command, argument) ->
                command.equals("RNFR") && argument.endsWith(FtpSession.TEMP_SUFFIX) ? Reaction.DROP : Reaction.PROCEED);
        FtpSession session = server.open();
        try {
            assertThatThrownBy(() -> session.put(TARGET, "new".getBytes(), false, true, true))
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("could not be restored");
            assertThat(session.isUsable()).isFalse();
        } finally {
            session.close();
        }
        List<String> files = filesOnDisk();
        assertThat(files).hasSize(2).noneMatch(name -> name.equals("report.csv"));
        assertThat(files).anyMatch(name -> name.endsWith(FtpSession.BACKUP_SUFFIX));
        assertThat(files).anyMatch(name -> name.endsWith(FtpSession.TEMP_SUFFIX));
    }

    @Test
    void aBackupThatCannotBeDeletedDoesNotFailAConfirmedReplacement() throws Exception {
        seed("old");
        ftp.intercept((command, argument) -> command.equals("DELE") && argument.endsWith(FtpSession.BACKUP_SUFFIX)
                ? Reaction.REFUSE
                : Reaction.PROCEED);
        Logger logger = (Logger) LoggerFactory.getLogger(FtpSession.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try (FtpSession s = server.open()) {
            var result = s.put(TARGET, "new".getBytes(), false, true, true);
            assertThat(result.atomic()).isTrue();
        } finally {
            logger.detachAppender(logs);
        }
        assertThat(onDisk("report.csv")).hasContent("new");
        assertThat(filesOnDisk()).anyMatch(name -> name.endsWith(FtpSession.BACKUP_SUFFIX));
        assertThat(logs.list)
                .filteredOn(event -> event.getLevel() == Level.WARN)
                .anySatisfy(event -> assertThat(event.getFormattedMessage())
                        .contains("could not be deleted")
                        .doesNotContain("report"));
    }

    @Test
    void anOverwritingUploadOntoADirectoryIsRefusedAndTheDirectoryStays() throws Exception {
        Files.createDirectories(onDisk("report.csv"));
        Files.writeString(onDisk("report.csv/inner.txt"), "keep");
        try (FtpSession s = server.open()) {
            assertThatThrownBy(() -> s.put(TARGET, "new".getBytes(), false, true, true))
                    .hasMessageContaining("is a directory");
        }
        assertThat(onDisk("report.csv/inner.txt")).hasContent("keep");
        assertThat(filesOnDisk()).containsExactly("report.csv");
    }

    // ---- move ----

    @Test
    void anOverwritingMoveLeavesNoBackupFile() throws Exception {
        seed("old");
        Files.writeString(onDisk("incoming.csv"), "new");
        try (FtpSession s = server.open()) {
            s.move("/data/incoming.csv", TARGET, false, true);
        }
        assertThat(onDisk("report.csv")).hasContent("new");
        assertThat(filesOnDisk()).containsExactly("report.csv");
    }

    @Test
    void aMoveThatCannotTakeTheTargetPutsTheTargetBack() throws Exception {
        seed("old");
        Files.writeString(onDisk("incoming.csv"), "new");
        ftp.intercept(refuseRnto((from, to) -> from.equals("/data/incoming.csv")));
        try (FtpSession s = server.open()) {
            assertThatThrownBy(() -> s.move("/data/incoming.csv", TARGET, false, true))
                    .hasMessageContaining("reply 550");
        }
        assertThat(onDisk("report.csv")).hasContent("old");
        assertThat(onDisk("incoming.csv")).hasContent("new");
        assertThat(filesOnDisk()).containsExactly("incoming.csv", "report.csv");
    }

    @Test
    void aMoveThatCannotRestoreTheTargetKeepsTheBackupAndTheSource() throws Exception {
        seed("old");
        Files.writeString(onDisk("incoming.csv"), "new");
        ftp.intercept(refuseRnto((from, to) -> to.equals(TARGET)));
        try (FtpSession s = server.open()) {
            assertThatThrownBy(() -> s.move("/data/incoming.csv", TARGET, false, true))
                    .hasMessageContaining("could not be restored")
                    .hasMessageContaining("the source is unchanged");
        }
        assertThat(onDisk("incoming.csv")).hasContent("new");
        String backup = filesOnDisk().stream()
                .filter(name -> name.endsWith(FtpSession.BACKUP_SUFFIX))
                .findFirst()
                .orElseThrow();
        assertThat(onDisk(backup)).hasContent("old");
        assertThat(onDisk("report.csv")).doesNotExist();
    }
}
