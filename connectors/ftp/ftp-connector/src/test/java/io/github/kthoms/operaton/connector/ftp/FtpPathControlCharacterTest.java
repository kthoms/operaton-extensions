/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.ftp.FtpSession.ListOptions;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Every C0 control character, DEL and every C1 control character is refused in a path, before any command is sent. */
class FtpPathControlCharacterTest {

    private static List<Character> controlCharacters() {
        List<Character> controls = new ArrayList<>();
        for (char c = 0; c <= 0x1f; c++) {
            controls.add(c);
        }
        controls.add((char) 0x7f);
        for (char c = 0x80; c <= 0x9f; c++) {
            controls.add(c);
        }
        return controls;
    }

    @Test
    void everyControlCharacterIsRefusedInAPath() {
        for (char c : controlCharacters()) {
            String path = "/data/a" + c + "b";
            assertThatThrownBy(() -> FtpSession.requirePath(path))
                    .as("U+%04X", (int) c)
                    .isInstanceOf(FtpConnectorException.class)
                    .hasMessageContaining("control character")
                    .hasMessageNotContaining("/data");
        }
    }

    @Test
    void namesWithSpacesAndUnicodeAreStillAccepted() {
        for (String path : List.of(
                "/data/Bestellung M\u00e4rz (final) #1.csv",
                "relative name.txt",
                "/a b/c",
                "/\u65e5\u672c\u8a9e/\ud83d\ude00.txt")) {
            assertThatCode(() -> FtpSession.requirePath(path)).doesNotThrowAnyException();
        }
    }

    @Test
    void noControlCharacterReachesTheServerFromAnyOperation(@TempDir Path root) throws Exception {
        try (FtpTestServer ftp = FtpTestServer.plain(root);
                FtpServer server = new FtpServer("demo", ftp.config());
                FtpSession s = server.open()) {
            ftp.clearCommands();
            for (char c : controlCharacters()) {
                String bad = "/data/x" + c;
                assertThatThrownBy(() -> s.stat(bad)).isInstanceOf(FtpConnectorException.class);
                assertThatThrownBy(() -> s.exists(bad)).isInstanceOf(FtpConnectorException.class);
                assertThatThrownBy(() -> s.get(bad, 10, false)).isInstanceOf(FtpConnectorException.class);
                assertThatThrownBy(() -> s.put(bad, new byte[] {1}, true, true, true))
                        .isInstanceOf(FtpConnectorException.class);
                assertThatThrownBy(() -> s.list(bad, ListOptions.filesIn(1))).isInstanceOf(FtpConnectorException.class);
                assertThatThrownBy(() -> s.move(bad, "/data/y", true, true)).isInstanceOf(FtpConnectorException.class);
                assertThatThrownBy(() -> s.move("/data/y", bad, true, true)).isInstanceOf(FtpConnectorException.class);
                assertThatThrownBy(() -> s.delete(bad, true, true)).isInstanceOf(FtpConnectorException.class);
                assertThatThrownBy(() -> s.mkdir(bad, true)).isInstanceOf(FtpConnectorException.class);
            }
            assertThat(ftp.commands()).as("no command reached the server").isEmpty();
        }
    }
}
