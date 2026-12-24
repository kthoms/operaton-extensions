/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import org.junit.jupiter.api.TestInstance;

/** The session operations with MLSD/MLST (exact times, typed entries). */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FtpSessionMlsdTest extends AbstractFtpSessionTest {

    @Override
    FtpServerConfig config() {
        FtpTestSupport.ensureStarted();
        FtpServerConfig config = FtpTestSupport.demo();
        config.setMlsd(true);
        return config;
    }
}
