/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.msgraph.example;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Entry point of the scenario: submits a signed contract for approval and filing. */
@Service
public class ContractService {

    public static final String PROCESS_KEY = "contract-approval";

    private final RuntimeService runtimeService;
    private final String teamId;
    private final String channelId;

    public ContractService(
            RuntimeService runtimeService,
            @Value("${contracts.teams.team-id}") String teamId,
            @Value("${contracts.teams.channel-id}") String channelId) {
        this.runtimeService = runtimeService;
        this.teamId = teamId;
        this.channelId = channelId;
    }

    /**
     * Starts the approval of a signed contract. After approval the process files the PDF in the
     * SharePoint library under {@code Contracts/<contractId>/<name>} and announces it in the Teams channel.
     *
     * @return the process instance id
     */
    public String submit(String contractId, String name, byte[] signedPdf, String authorEmail) {
        FileValue contract = Variables.fileValue(name)
                .file(signedPdf)
                .mimeType("application/pdf")
                .create();
        Map<String, Object> variables = new HashMap<>();
        variables.put("contractId", Objects.requireNonNull(contractId, "contractId is required"));
        variables.put("contractName", name);
        variables.put("authorEmail", authorEmail);
        variables.put("contract", contract);
        variables.put("teamId", teamId);
        variables.put("channelId", channelId);
        return runtimeService.startProcessInstanceByKey(PROCESS_KEY, variables).getId();
    }
}
