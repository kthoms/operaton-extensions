/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.delegate;

import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;

/** Uploads a file ({@code webdav-put}). Parameters and results: see {@link AbstractWebdavDelegate} and the README. */
public class WebdavPutDelegate extends AbstractWebdavDelegate {

    /** Finds the servers through the engine that runs the task. */
    public WebdavPutDelegate() {
        super(WebdavAction.PUT, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public WebdavPutDelegate(WebdavServerRegistry registry) {
        super(WebdavAction.PUT, registry);
    }
}
