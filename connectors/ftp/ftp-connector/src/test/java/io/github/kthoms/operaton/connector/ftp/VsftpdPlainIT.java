/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import java.io.IOException;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Every file operation (atomic and overwriting upload, download, listing with {@code LIST}, move, delete, mkdir)
 * against a real vsftpd over plain FTP.
 */
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VsftpdPlainIT extends AbstractFtpSessionTest {

    @Container
    static final VsftpdContainer VSFTPD = plain();

    private static VsftpdContainer plain() {
        try {
            return new VsftpdContainer(false, null, 21100);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot configure the FTP container", e);
        }
    }

    @Override
    FtpServerConfig config() {
        return VSFTPD.connectorConfig(null);
    }
}
