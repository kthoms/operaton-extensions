/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.delegate;

import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;

/** Lists a collection ({@code webdav-list}). Parameters and results: see {@link AbstractWebdavDelegate} and the README. */
public class WebdavListDelegate extends AbstractWebdavDelegate {

    /** Finds the servers through the engine that runs the task. */
    public WebdavListDelegate() {
        super(WebdavAction.LIST, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public WebdavListDelegate(WebdavServerRegistry registry) {
        super(WebdavAction.LIST, registry);
    }
}
