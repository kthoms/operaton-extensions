/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.WIREMOCK;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.openbanking.internal.OpenBankingAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * CFG-9 through the real engine (operaton.cfg.xml: Spin JSON, string-variable-limit 2000): a result text of exactly
 * the limit is a String variable, one character more is a JSON object value that reads back as the same String. The
 * text is the transaction list the delegate writes; one counterparty name is padded until the list is the wanted
 * length.
 */
class OpenBankingLongTextEngineTest {

    private static final int LIMIT = 2000;
    private static final String TRANSACTIONS = "/api/v2/accounts/" + ACC + "/transactions/";

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deploy() {
        // referencing the stubs starts WireMock before the engine's first use
        WIREMOCK.resetAll();
        Stubs.gcToken();
        Stubs.gcRequisition(REQ, "LN", "r", List.of(ACC));
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("open-banking-long-text")
                .addClasspathResource("bpmn/transactions-delegate.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    private static void stubTransactions(int nameLength) {
        WIREMOCK.stubFor(get(urlPathEqualTo(TRANSACTIONS))
                .willReturn(json(
                        200,
                        "{\"transactions\":{\"booked\":[{\"transactionId\":\"t1\",\"bookingDate\":\"2026-05-15\","
                                + "\"transactionAmount\":{\"currency\":\"EUR\",\"amount\":\"-1.00\"},"
                                + "\"creditorName\":\"" + "x".repeat(nameLength) + "\"}],\"pending\":[]}}")));
    }

    /**
     * The length of the transaction list text with a one character counterparty name (an empty one is left out of the
     * list), found with the same action.
     */
    private static int baseLength() {
        stubTransactions(1);
        Object text = Stubs.run(
                        Stubs.registry(Stubs.gocardless()),
                        OpenBankingAction.TRANSACTIONS_READ,
                        "consentId",
                        REQ,
                        "accountId",
                        ACC,
                        "dateFrom",
                        "2026-05-01",
                        "dateTo",
                        "2026-05-31")
                .get("transactions");
        return ((String) text).length();
    }

    @ParameterizedTest
    @ValueSource(ints = {LIMIT, LIMIT + 1})
    void aResultTextAtTheLimitIsAStringAndOneMoreIsAJsonObjectValueThatReadsBackTheSame(int length) {
        stubTransactions(length - baseLength() + 1);
        Map<String, Object> variables = new HashMap<>();
        variables.put("connection", "gc");
        variables.put("consentId", REQ);
        variables.put("accountId", ACC);
        ProcessInstance instance =
                engine.getRuntimeService().startProcessInstanceByKey("transactions-delegate", variables);

        engine.getManagementService()
                .executeJob(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getId());

        // the process has ended: read what it stored from the history
        HistoricVariableInstance stored = variable(instance, "openBankingTransactions");
        assertThat(stored.getValue()).isInstanceOf(String.class);
        String text = (String) stored.getValue();
        assertThat(text).hasSize(length).contains("\"id\":\"t1\"");
        assertThat(stored.getTypeName()).isEqualTo(length <= LIMIT ? "string" : "object");
        assertThat(variable(instance, "openBankingTransactionCount").getValue()).isEqualTo(1);
    }

    private static HistoricVariableInstance variable(ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
    }
}
