/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.delegate;

import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;

/** Moves a file or collection ({@code webdav-move}). Parameters and results: see {@link AbstractWebdavDelegate} and the README. */
public class WebdavMoveDelegate extends AbstractWebdavDelegate {

    /** Finds the servers through the engine that runs the task. */
    public WebdavMoveDelegate() {
        super(WebdavAction.MOVE, null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public WebdavMoveDelegate(WebdavServerRegistry registry) {
        super(WebdavAction.MOVE, registry);
    }
}
