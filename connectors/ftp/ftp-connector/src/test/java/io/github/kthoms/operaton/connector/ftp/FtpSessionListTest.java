/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import org.junit.jupiter.api.TestInstance;

/** The session operations with the LIST command (the listing is parsed). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FtpSessionListTest extends AbstractFtpSessionTest {

    @Override
    FtpServerConfig config() {
        FtpTestSupport.ensureStarted();
        FtpServerConfig config = FtpTestSupport.demo();
        config.setMlsd(false);
        return config;
    }
}
