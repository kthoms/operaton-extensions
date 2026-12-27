/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.delegate;

import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;

/** Deletes a file or collection ({@code webdav-delete}). Parameters and results: see {@link AbstractWebdavDelegate} and the README. */
public class WebdavDeleteDelegate extends AbstractWebdavDelegate {

    /** Finds the servers through the engine that runs the task. */
    public WebdavDeleteDelegate() {
        super(WebdavAction.DELETE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public WebdavDeleteDelegate(WebdavServerRegistry registry) {
        super(WebdavAction.DELETE, registry);
    }
}
