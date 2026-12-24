/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.delegate;

import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;

/** Creates a collection ({@code webdav-mkcol}). Parameters and results: see {@link AbstractWebdavDelegate} and the README. */
public class WebdavMkcolDelegate extends AbstractWebdavDelegate {

    /** Finds the servers through the engine that runs the task. */
    public WebdavMkcolDelegate() {
        super(WebdavAction.MKCOL, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public WebdavMkcolDelegate(WebdavServerRegistry registry) {
        super(WebdavAction.MKCOL, registry);
    }
}
