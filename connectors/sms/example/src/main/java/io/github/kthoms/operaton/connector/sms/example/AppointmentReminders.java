/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.stereotype.Service;

/** Starts the reminder of a booked appointment; the appointment id is the business key. */
@Service
public class AppointmentReminders {

    private final RuntimeService runtimeService;

    public AppointmentReminders(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts the appointment-reminder process.
     *
     * @param mobile the patient's mobile number in E.164 form, for example +4915112345678
     */
    public ProcessInstance remind(String appointmentId, String patientName, String mobile, String appointmentTime) {
        return runtimeService.startProcessInstanceByKey(
                "appointment-reminder",
                appointmentId,
                Map.of("patientName", patientName, "mobile", mobile, "appointmentTime", appointmentTime));
    }
}
