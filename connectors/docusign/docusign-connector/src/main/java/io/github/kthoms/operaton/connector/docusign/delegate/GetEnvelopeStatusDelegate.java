/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.delegate;

import io.github.kthoms.operaton.connector.docusign.DocusignClient;
import io.github.kthoms.operaton.connector.docusign.EnvelopeSummary;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Reads an envelope's status. Input parameters: {@code envelopeId}, optional {@code resultPrefix}. Results: {@code
 * docusignEnvelopeId}, {@code docusignStatus}, {@code docusignStatusDateTime} and, for a voided envelope, {@code
 * docusignVoidedReason}.
 */
public class GetEnvelopeStatusDelegate extends AbstractDocusignDelegate {

    public GetEnvelopeStatusDelegate() {
        super();
    }

    public GetEnvelopeStatusDelegate(DocusignClient client) {
        super(client);
    }

    @Override
    protected void run(DocusignClient client, DelegateExecution execution) {
        EnvelopeSummary envelope = client.getEnvelope(required(execution, "envelopeId"));
        execution.setVariable(resultName(execution, "envelopeId"), envelope.envelopeId());
        execution.setVariable(resultName(execution, "status"), envelope.status());
        if (envelope.statusDateTime() != null) {
            execution.setVariable(resultName(execution, "statusDateTime"), envelope.statusDateTime());
        }
        if (envelope.voidedReason() != null) {
            execution.setVariable(resultName(execution, "voidedReason"), envelope.voidedReason());
        }
    }
}
