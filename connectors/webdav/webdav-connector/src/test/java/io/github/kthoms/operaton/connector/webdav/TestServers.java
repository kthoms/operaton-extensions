/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

/** Server configurations for operaton.cfg.xml, built from the shared httpd container. */
public final class TestServers {

    private TestServers() {}

    public static WebdavServerConfig main() {
        WebdavContainerSupport.ensureStarted();
        WebdavServerConfig config = WebdavContainerSupport.demo();
        config.setMaxDownloadBytes(1024 * 1024);
        return config;
    }

    public static WebdavServerConfig token() {
        WebdavContainerSupport.ensureStarted();
        return WebdavContainerSupport.token();
    }
}
