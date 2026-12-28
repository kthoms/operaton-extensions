/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.apache.ftpserver.ftplet.FtpException;

/**
 * One plain FTP server shared by the tests of the JVM, for those that do not care about the transport. Its
 * directory is a temporary one that is removed when the JVM ends.
 */
public final class FtpTestSupport {

    private static final FtpTestServer SERVER;
    private static final FtpTestServer TLS_SERVER;

    static {
        try {
            Path root = Files.createTempDirectory("ftp-tests");
            SERVER = FtpTestServer.plain(root.resolve("plain"));
            var pki = TestCertificates.create(root, "untrusted", "localhost", "dns:localhost,ip:127.0.0.1");
            TLS_SERVER = FtpTestServer.tls(root.resolve("tls"), FtpTestServer.Mode.EXPLICIT, pki.keyStore());
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                SERVER.close();
                TLS_SERVER.close();
                deleteQuietly(root);
            }));
        } catch (IOException | FtpException | InterruptedException e) {
            throw new IllegalStateException("Cannot start the embedded FTP servers", e);
        }
    }

    private FtpTestSupport() {}

    /** Forces the class initialisation (starts the server). */
    public static void ensureStarted() {
        // the static initializer did the work
    }

    public static FtpTestServer server() {
        return SERVER;
    }

    /** The server configuration used by most tests. */
    public static FtpServerConfig demo() {
        return SERVER.config();
    }

    /** The configuration of an FTPS server whose certificate is signed by nobody the JVM trusts. */
    public static FtpServerConfig untrustedTls() {
        return TLS_SERVER.config();
    }

    /** The directory on disk behind the server's {@code /}. */
    public static Path root() {
        return SERVER.root();
    }

    private static void deleteQuietly(Path root) {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder())
                    .forEach(path -> path.toFile().delete());
        } catch (IOException e) {
            // a shutdown hook has nobody to tell; the directory is below java.io.tmpdir
            System.err.println("Could not remove " + root + ": " + e);
        }
    }
}
