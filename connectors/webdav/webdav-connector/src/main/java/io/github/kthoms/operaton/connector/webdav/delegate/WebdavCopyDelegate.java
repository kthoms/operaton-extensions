/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.delegate;

import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;

/** Copies a file or collection ({@code webdav-copy}). Parameters and results: see {@link AbstractWebdavDelegate} and the README. */
public class WebdavCopyDelegate extends AbstractWebdavDelegate {

    /** Finds the servers through the engine that runs the task. */
    public WebdavCopyDelegate() {
        super(WebdavAction.COPY, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public WebdavCopyDelegate(WebdavServerRegistry registry) {
        super(WebdavAction.COPY, registry);
    }
}
