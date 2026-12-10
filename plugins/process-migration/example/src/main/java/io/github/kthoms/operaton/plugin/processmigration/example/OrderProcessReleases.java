/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processmigration.example;

import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.repository.Deployment;
import org.springframework.stereotype.Service;

/** Deploys the two versions of the order process and starts orders; stands in for the release pipeline. */
@Service
public class OrderProcessReleases {

    static final String KEY = "order-process";

    private final ProcessEngine processEngine;

    public OrderProcessReleases(ProcessEngine processEngine) {
        this.processEngine = processEngine;
    }

    /** Deploys {@code bpmn/v<version>/order-process.bpmn} as a new version of the process. */
    public Deployment deploy(int version) {
        String resource = "bpmn/v" + version + "/order-process.bpmn";
        return processEngine
                .getRepositoryService()
                .createDeployment()
                .name("order-process-v" + version)
                .addClasspathResource(resource)
                .deploy();
    }

    /** Starts an order in the latest deployed version; the amount is a string in version 1. */
    public String startOrder(String customer, String amount) {
        return processEngine
                .getRuntimeService()
                .startProcessInstanceByKey(KEY, Map.of("customer", customer, "amount", amount, "legacyFlag", true))
                .getId();
    }
}
