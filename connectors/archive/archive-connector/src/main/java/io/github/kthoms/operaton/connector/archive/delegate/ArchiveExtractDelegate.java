/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.delegate;

import io.github.kthoms.operaton.connector.archive.operation.ArchiveAction;
import io.github.kthoms.operaton.connector.archive.operation.ArchiveOperation;
import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import io.github.kthoms.operaton.connector.archive.service.ArchiveService;
import java.util.Map;

/**
 * The delegate of {@code archive-extract}: {@code operaton:delegateExpression="${archiveExtract}"}, with the parameters of the
 * connector as input parameters of the service task. See {@link AbstractArchiveDelegate} for how outputs are stored.
 */
public class ArchiveExtractDelegate extends AbstractArchiveDelegate {

    public ArchiveExtractDelegate(ArchiveService service) {
        super(service, ArchiveOperation.EXTRACT);
    }

    /** The delegate cannot store the list of extracted files, so it needs {@code variablePrefix}. */
    @Override
    void check(Map<String, Object> parameters) {
        if (parameters.get(ArchiveAction.VARIABLE_PREFIX) == null) {
            throw new ArchiveConnectorException(
                    "The archiveExtract delegate needs the input parameter 'variablePrefix': it stores each file as"
                            + " a file variable <variablePrefix><n>");
        }
    }
}
