/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.delegate;

import io.github.kthoms.operaton.connector.archive.operation.ArchiveOperation;
import io.github.kthoms.operaton.connector.archive.service.ArchiveService;

/**
 * The delegate of {@code archive-create}: {@code operaton:delegateExpression="${archiveCreate}"}, with the parameters of the
 * connector as input parameters of the service task. See {@link AbstractArchiveDelegate} for how outputs are stored.
 */
public class ArchiveCreateDelegate extends AbstractArchiveDelegate {

    public ArchiveCreateDelegate(ArchiveService service) {
        super(service, ArchiveOperation.CREATE);
    }
}
