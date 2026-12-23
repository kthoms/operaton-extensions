/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * Runs a send: parameters in, result parameters out. Shared by the connector and the delegate, so both behave the same.
 */
public final class WhatsappActions {

    private WhatsappActions() {}

    /**
     * Validates the parameters, sends the message and maps the confirmation.
     *
     * <p>The result has {@code messageId}, {@code recipient} (the {@code wa_id} WhatsApp resolved) and {@code
     * messageStatus}; a value the confirmation did not carry is {@code null} (the message was accepted all the same).
     *
     * @param account the configured account
     * @param parameters the call's parameters, see the README
     * @param strict whether an unknown parameter is an error (connector) or ignored (delegate)
     * @param extra parameter names the caller handles itself
     * @throws BpmnError when WhatsApp answers with a failure that {@code bpmnErrorOn} selects
     * @throws WhatsappApiException for every other error answer
     * @throws WhatsappBusinessException for invalid parameters or a failure to reach WhatsApp
     */
    public static Map<String, Object> execute(
            WhatsappAccount account, Map<String, Object> parameters, boolean strict, Set<String> extra) {
        WhatsappCall call = WhatsappParams.parse(parameters, strict, extra);
        SendResult result;
        try {
            result = account.send(call);
        } catch (WhatsappApiException e) {
            if (call.bpmnErrorOn().contains(e.kind())) {
                throw new BpmnError(e.kind().bpmnErrorCode(), e.getMessage());
            }
            throw e;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("messageId", result.messageId());
        out.put("recipient", result.recipient());
        out.put("messageStatus", result.messageStatus());
        return out;
    }
}
