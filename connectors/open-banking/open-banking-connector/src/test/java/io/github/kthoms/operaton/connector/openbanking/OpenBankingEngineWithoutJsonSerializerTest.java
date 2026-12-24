/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.openbanking;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.ACC;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.INST;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.REQ;
import static io.github.kthoms.operaton.connector.openbanking.Stubs.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.runtime.VariableInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/**
 * An engine without the Spin JSON serializer (sibling of connectors/stripe's StripeEngineWithoutJsonSerializerTest):
 * a consent creation whose stored results may exceed the string-variable-limit is refused before any request,
 * because a failure to store them after the provider created the consent would make the job retry look for it
 * again; at the bound it runs. A read whose result is too long fails after the read (harmless to repeat) and commits
 * nothing.
 */
class OpenBankingEngineWithoutJsonSerializerTest {

    private static final WireMockServer WIREMOCK = Stubs.WIREMOCK;

    private static ProcessEngine engine(String name, int limit) {
        OpenBankingPlugin plugin = new OpenBankingPlugin();
        plugin.setDefaultConnection("gc");
        plugin.setStringVariableLimit(limit);
        plugin.setConnections(Map.of("gc", Stubs.gocardless()));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        configuration.setProcessEnginePlugins(List.of(new ConnectProcessEnginePlugin(), plugin)); // no Spin
        ProcessEngine built = configuration.buildProcessEngine();
        built.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/consent-create-delegate.bpmn")
                .addClasspathResource("bpmn/transactions-delegate.bpmn")
                .deploy();
        return built;
    }

    @BeforeEach
    void reset() {
        WIREMOCK.resetAll();
        Stubs.gcToken();
        Stubs.gcEmptyRequisitionList();
        Stubs.gcCreateAgreement();
        Stubs.gcCreateRequisition("derived");
        Stubs.gcRequisition(REQ, "LN", "applicant-4711", List.of(ACC));
        WIREMOCK.stubFor(get(urlPathEqualTo("/api/v2/accounts/" + ACC + "/transactions/"))
                .willReturn(json(200, Stubs.GC_TRANSACTIONS)));
    }

    private static void runJob(ProcessEngine engine, ProcessInstance instance) {
        engine.getManagementService()
                .executeJob(engine.getManagementService()
                        .createJobQuery()
                        .processInstanceId(instance.getId())
                        .singleResult()
                        .getId());
    }

    private static void createConsent(ProcessEngine engine) {
        runJob(
                engine,
                engine.getRuntimeService()
                        .startProcessInstanceByKey("consent-create-delegate", Map.of("institution", INST)));
    }

    /** The edge of the consent bound (the longest stored text, 256): 256 sends, 255 is refused with no request. */
    @ParameterizedTest
    @ValueSource(ints = {256, 255})
    void aConsentCreationRunsAtTheBoundAndIsRefusedWithoutAnyRequestOneBelow(int limit) {
        ProcessEngine engine = engine("open-banking-no-spin-consent-" + limit, limit);
        try {
            if (limit >= 256) {
                createConsent(engine);
                assertThat(WIREMOCK.findAll(com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor(
                                urlPathEqualTo("/api/v2/requisitions/"))))
                        .hasSize(1);
                assertThat(engine.getRuntimeService()
                                .createVariableInstanceQuery()
                                .variableName("openBankingConsentId")
                                .singleResult()
                                .getValue())
                        .isEqualTo(REQ);
            } else {
                assertThatThrownBy(() -> createConsent(engine))
                        .hasStackTraceContaining(
                                "Refused the Open Banking operation 'open-banking-consent-create' before the call")
                        .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                        .hasStackTraceContaining("raise the string-variable-limit to at least 256");
                assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
            }
        } finally {
            engine.close();
        }
    }

    @Test
    void aReadWhoseResultIsTooLongFailsAfterTheReadAndCommitsNothing() {
        ProcessEngine engine = engine("open-banking-no-spin-read", 100);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "transactions-delegate", Map.of("connection", "gc", "consentId", REQ, "accountId", ACC));

            assertThatThrownBy(() -> runJob(engine, instance))
                    .hasStackTraceContaining("engine has no serializer for the data format application/json");
            assertThat(WIREMOCK.findAll(com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor(
                            urlPathEqualTo("/api/v2/accounts/" + ACC + "/transactions/"))))
                    .hasSize(1);
            assertThat(engine.getRuntimeService()
                            .createVariableInstanceQuery()
                            .processInstanceIdIn(instance.getId())
                            .list())
                    .extracting(VariableInstance::getName)
                    .noneMatch(name -> name.startsWith("openBanking"));
        } finally {
            engine.close();
        }
    }

    @Test
    void aReadWhoseResultFitsWorksWithoutSpin() {
        ProcessEngine engine = engine("open-banking-no-spin-fits", 2000);
        try {
            ProcessInstance instance = engine.getRuntimeService()
                    .startProcessInstanceByKey(
                            "transactions-delegate", Map.of("connection", "gc", "consentId", REQ, "accountId", ACC));

            runJob(engine, instance);

            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("openBankingTransactionCount")
                            .singleResult()
                            .getValue())
                    .isEqualTo(3);
        } finally {
            engine.close();
        }
    }
}
