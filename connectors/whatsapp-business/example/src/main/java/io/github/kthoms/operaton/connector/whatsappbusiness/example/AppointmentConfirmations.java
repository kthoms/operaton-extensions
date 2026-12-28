/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/** Starts the process {@code appointment-confirmation} for an appointment. */
@Service
public class AppointmentConfirmations {

    private final RuntimeService runtimeService;

    public AppointmentConfirmations(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Asks the patient on WhatsApp to confirm or cancel.
     *
     * @param appointmentId the business key of the process instance
     * @param patientName the name used in the message
     * @param mobile the patient's WhatsApp number in international format
     * @param appointmentTime the time used in the message
     * @return the started process instance, waiting for the reply
     */
    public ProcessInstance ask(String appointmentId, String patientName, String mobile, String appointmentTime) {
        return runtimeService.startProcessInstanceByKey(
                "appointment-confirmation",
                appointmentId,
                Map.of("patientName", patientName, "mobile", mobile, "appointmentTime", appointmentTime));
    }
}
