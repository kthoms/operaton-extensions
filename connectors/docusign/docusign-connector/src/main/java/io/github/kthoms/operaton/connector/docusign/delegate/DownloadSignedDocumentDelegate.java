/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.delegate;

import io.github.kthoms.operaton.connector.docusign.DocusignClient;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * Downloads the combined PDF of all documents of an envelope (bounded by {@code max-document-bytes}) and stores it
 * as a file variable. Input parameters: {@code envelopeId}, optional {@code resultPrefix}. Results: {@code
 * docusignDocument} (a file value named {@code <envelopeId>.pdf}, {@code application/pdf}) and {@code
 * docusignDocumentBytes} (its size, a Long). Run it after the {@code completed} event; the file is stored in the
 * engine's database, so keep {@code max-document-bytes} small and move the file on soon.
 */
public class DownloadSignedDocumentDelegate extends AbstractDocusignDelegate {

    public DownloadSignedDocumentDelegate() {
        super();
    }

    public DownloadSignedDocumentDelegate(DocusignClient client) {
        super(client);
    }

    @Override
    protected void run(DocusignClient client, DelegateExecution execution) {
        String envelopeId = required(execution, "envelopeId");
        byte[] pdf = client.downloadCombinedDocument(envelopeId);
        FileValue file = Variables.fileValue(envelopeId + ".pdf")
                .file(pdf)
                .mimeType("application/pdf")
                .create();
        execution.setVariable(resultName(execution, "document"), file);
        execution.setVariable(resultName(execution, "documentBytes"), (long) pdf.length);
    }
}
