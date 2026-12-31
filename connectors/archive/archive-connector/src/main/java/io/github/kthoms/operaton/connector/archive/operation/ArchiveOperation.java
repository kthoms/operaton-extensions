/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.operation;

/** The operations of the connector; each is one connector id and one delegate. */
public enum ArchiveOperation {
    /** Creates a ZIP, TAR, TAR_GZ or GZIP archive from files. */
    CREATE("archive-create"),
    /** Extracts the files of an archive. */
    EXTRACT("archive-extract"),
    /** Lists the entries of an archive. */
    LIST("archive-list");

    private final String connectorId;

    ArchiveOperation(String connectorId) {
        this.connectorId = connectorId;
    }

    /** The connector id used in BPMN: {@code <operaton:connectorId>archive-create</operaton:connectorId>}. */
    public String connectorId() {
        return connectorId;
    }
}
