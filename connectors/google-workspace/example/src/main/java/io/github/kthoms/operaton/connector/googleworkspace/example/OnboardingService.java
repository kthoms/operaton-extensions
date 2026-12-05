/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Starts the onboarding of one employee; the sheet and the Drive root folder come from application.yaml. */
@Service
public class OnboardingService {

    private final RuntimeService runtimeService;
    private final String rosterSheetId;
    private final String rootFolderId;

    public OnboardingService(
            RuntimeService runtimeService,
            @Value("${onboarding.roster-sheet-id}") String rosterSheetId,
            @Value("${onboarding.root-folder-id}") String rootFolderId) {
        this.runtimeService = runtimeService;
        this.rosterSheetId = rosterSheetId;
        this.rootFolderId = rootFolderId;
    }

    /** @return the id of the started process instance */
    public String onboard(String employeeName, String email, String department, String startDate) {
        return runtimeService
                .startProcessInstanceByKey(
                        "employee-onboarding",
                        Map.of(
                                "employeeName", employeeName,
                                "email", email,
                                "department", department,
                                "startDate", startDate,
                                "rosterSheetId", rosterSheetId,
                                "rootFolderId", rootFolderId))
                .getId();
    }
}
