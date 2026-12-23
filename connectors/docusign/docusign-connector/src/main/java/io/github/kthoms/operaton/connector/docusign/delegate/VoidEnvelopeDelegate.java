/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.delegate;

import io.github.kthoms.operaton.connector.docusign.DocusignClient;
import io.github.kthoms.operaton.connector.docusign.EnvelopeSummary;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Voids an envelope that is not completed. Input parameters: {@code envelopeId}, {@code reason} (shown to the
 * recipients), optional {@code resultPrefix}. Results: {@code docusignEnvelopeId}, {@code docusignStatus} ({@code
 * voided}). An envelope that is voided already counts as success; a completed or declined one fails the task.
 */
public class VoidEnvelopeDelegate extends AbstractDocusignDelegate {

    public VoidEnvelopeDelegate() {
        super();
    }

    public VoidEnvelopeDelegate(DocusignClient client) {
        super(client);
    }

    @Override
    protected void run(DocusignClient client, DelegateExecution execution) {
        EnvelopeSummary voided = client.voidEnvelope(required(execution, "envelopeId"), required(execution, "reason"));
        execution.setVariable(resultName(execution, "envelopeId"), voided.envelopeId());
        execution.setVariable(resultName(execution, "status"), voided.status());
    }
}
