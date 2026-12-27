/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.delegate;

import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;

/** Downloads a file ({@code webdav-get}). Parameters and results: see {@link AbstractWebdavDelegate} and the README. */
public class WebdavGetDelegate extends AbstractWebdavDelegate {

    /** Finds the servers through the engine that runs the task. */
    public WebdavGetDelegate() {
        super(WebdavAction.GET, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public WebdavGetDelegate(WebdavServerRegistry registry) {
        super(WebdavAction.GET, registry);
    }
}
