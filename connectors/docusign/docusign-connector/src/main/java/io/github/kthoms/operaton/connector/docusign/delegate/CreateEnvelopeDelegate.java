/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.delegate;

import io.github.kthoms.operaton.connector.docusign.DocusignClient;
import io.github.kthoms.operaton.connector.docusign.DocusignException;
import io.github.kthoms.operaton.connector.docusign.EnvelopeRequest;
import io.github.kthoms.operaton.connector.docusign.EnvelopeSummary;
import io.github.kthoms.operaton.connector.docusign.internal.CallContext;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * Creates an envelope from a template and sends it. Input parameters: {@code templateId}, {@code signers} (a list of
 * maps {@code roleName}, {@code name}, {@code email}, optional {@code tabs}: label to value), optional {@code
 * emailSubject}, {@code emailBlurb}, {@code sent} (default true), {@code idempotencyKey} (default derived from the
 * job), {@code resultPrefix}. Results: {@code docusignEnvelopeId}, {@code docusignStatus}, {@code
 * docusignStatusDateTime}.
 *
 * <p>A retried job creates no second envelope: the key is the DocuSign transaction id, looked up before every
 * create. A task that does not run in a job (no {@code operaton:asyncBefore}) has no derived key and needs an
 * explicit {@code idempotencyKey}.
 */
public class CreateEnvelopeDelegate extends AbstractDocusignDelegate {

    public CreateEnvelopeDelegate() {
        super();
    }

    public CreateEnvelopeDelegate(DocusignClient client) {
        super(client);
    }

    @Override
    protected void run(DocusignClient client, DelegateExecution execution) {
        String seed = text(execution, "idempotencyKey");
        if (seed == null) {
            CallContext context = CallContext.of(execution, client.callPasses());
            String reason = context.missingKeyReason();
            if (reason != null) {
                throw new DocusignException("docusign: cannot create an envelope safely: " + reason
                        + " (or set the input parameter idempotencyKey)");
            }
            seed = context.idempotencyKey();
        }
        EnvelopeRequest request = EnvelopeRequest.fromParameters(
                required(execution, "templateId"),
                execution.getVariableLocal("signers"),
                text(execution, "emailSubject"),
                text(execution, "emailBlurb"),
                flag(execution, "sent"),
                seed);
        EnvelopeSummary created = client.createEnvelope(request);
        execution.setVariable(resultName(execution, "envelopeId"), created.envelopeId());
        execution.setVariable(resultName(execution, "status"), created.status());
        if (created.statusDateTime() != null) {
            execution.setVariable(resultName(execution, "statusDateTime"), created.statusDateTime());
        }
    }
}
