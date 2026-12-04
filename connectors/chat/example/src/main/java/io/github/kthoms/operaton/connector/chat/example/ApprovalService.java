/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Starts approval requests. */
@Service
public class ApprovalService {

    public static final String PROCESS_KEY = "approval-escalation";

    private final RuntimeService runtimeService;

    public ApprovalService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts an approval.
     *
     * @param requestId business key and id shown in the chat messages
     * @param requester who asked
     * @param amount what is to be approved
     * @param overdueAfter ISO-8601 duration after which the approval counts as overdue, for example {@code PT24H}
     * @return the process instance id
     */
    public String request(String requestId, String requester, String amount, String overdueAfter) {
        return runtimeService
                .startProcessInstanceByKey(
                        PROCESS_KEY,
                        requestId,
                        Map.of(
                                "requestId",
                                requestId,
                                "requester",
                                requester,
                                "amount",
                                amount,
                                "overdueAfter",
                                overdueAfter))
                .getId();
    }
}
