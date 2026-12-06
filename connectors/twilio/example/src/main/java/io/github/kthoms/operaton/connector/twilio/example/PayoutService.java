/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio.example;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.variable.Variables;
import org.springframework.stereotype.Service;

/** Entry point of the scenario: asks a finance approver to confirm a large payout with a one-time code. */
@Service
public class PayoutService {

    public static final String PROCESS_KEY = "payout-confirmation";

    private final RuntimeService runtimeService;
    private final TaskService taskService;

    public PayoutService(RuntimeService runtimeService, TaskService taskService) {
        this.runtimeService = runtimeService;
        this.taskService = taskService;
    }

    /**
     * Starts the confirmation of a payout. The process texts a one-time code to {@code approverPhone}, waits for
     * the approver to enter it in Tasklist and, once the code is right, texts a release notice.
     *
     * @param approverPhone the approver's mobile number in E.164 format, for example {@code +4915112345678}
     * @return the process instance id
     */
    public String request(String payoutId, String amount, String approverPhone) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("payoutId", Objects.requireNonNull(payoutId, "payoutId is required"));
        variables.put("amount", Objects.requireNonNull(amount, "amount is required"));
        variables.put("approverPhone", Objects.requireNonNull(approverPhone, "approverPhone is required"));
        return runtimeService.startProcessInstanceByKey(PROCESS_KEY, variables).getId();
    }

    /**
     * Completes the "Enter the code" task of a confirmation. The code travels as a <em>transient</em> variable named
     * {@code otp}: it lives for this command only, is read by the {@code twilio-verify-check} connector
     * ({@code codeVariable}) and is never written to the database or the history. A wrong code returns the process to
     * "Enter the code"; a failing call to Twilio fails this command, the task stays open and the code can be entered
     * again.
     */
    public void enterCode(String taskId, String code) {
        taskService.complete(
                Objects.requireNonNull(taskId, "taskId is required"),
                Variables.putValueTyped(
                        "otp", Variables.stringValue(Objects.requireNonNull(code, "code is required"), true)));
    }
}
