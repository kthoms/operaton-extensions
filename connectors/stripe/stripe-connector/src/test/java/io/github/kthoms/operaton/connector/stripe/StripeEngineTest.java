/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The connectors and delegates run from BPMN in an embedded engine (H2). WireMock plays the unhappy Stripe, stripe-mock
 * the real API surface; both are wired in operaton.cfg.xml as the accounts {@code wm} and {@code mock}.
 */
class StripeEngineTest {

    // referencing the stubs here starts them, and publishes their ports, before the engine below is built
    private static final WireMockServer WIREMOCK = StripeStubs.WIREMOCK;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static final String CUSTOMER_OK =
            "{\"id\":\"cus_42\",\"object\":\"customer\",\"email\":\"jane@example.com\"}";
    private static final String CARD_DECLINED =
            "{\"error\":{\"type\":\"card_error\",\"code\":\"card_declined\",\"decline_code\":\"insufficient_funds\","
                    + "\"message\":\"Your card was declined.\"}}";

    @BeforeEach
    void deployProcesses() {
        WIREMOCK.resetAll();
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("stripe-test")
                .addClasspathResource("bpmn/customer-create-connector.bpmn")
                .addClasspathResource("bpmn/payment-intent-connector.bpmn")
                .addClasspathResource("bpmn/payment-intent-incident.bpmn")
                .addClasspathResource("bpmn/payment-intent-delegate.bpmn")
                .addClasspathResource("bpmn/refund-delegate.bpmn")
                .addClasspathResource("bpmn/unknown-parameter.bpmn")
                .addClasspathResource("bpmn/customer-create-sync.bpmn")
                .addClasspathResource("bpmn/refund-delegate-typo.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    private static ProcessInstance start(String key, Object... namesAndValues) {
        Map<String, Object> variables = new HashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            variables.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private static Job job(ProcessInstance instance) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
    }

    /** The key derived for the first call of an activity in the instance's job: the job keeps its id on a retry. */
    private static String derivedKey(ProcessInstance instance, String jobId, String activityId) {
        return "operaton-" + instance.getId() + "-" + jobId + "-" + activityId + "-1";
    }

    private static void runJob(ProcessInstance instance) {
        engine.getManagementService().executeJob(job(instance).getId());
    }

    private static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    private static long reached(ProcessInstance instance, String activityId) {
        return engine.getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId(activityId)
                .finished()
                .count();
    }

    private static Set<String> formPairs(LoggedRequest request) {
        return Set.of(request.getBodyAsString().split("&"));
    }

    @Test
    void theConnectorCreatesACustomerAndMapsTheResultsAndTheDerivedKeyIsSent() {
        WIREMOCK.stubFor(post("/v1/customers")
                .willReturn(aResponse().withHeader("Request-Id", "req_cus").withBody(CUSTOMER_OK)));

        ProcessInstance instance = start(
                "customer-create-connector",
                "account",
                "wm",
                "email",
                "jane@example.com",
                "name",
                "Jane Doe",
                "key",
                null,
                "orderId",
                "4711");
        String expectedKey = derivedKey(instance, job(instance).getId(), "createCustomer");
        runJob(instance);

        List<LoggedRequest> requests = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/customers")));
        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).getHeader("Idempotency-Key")).isEqualTo(expectedKey);
        assertThat(requests.get(0).getHeader("Authorization")).isEqualTo("Bearer " + TestAccounts.API_KEY);
        assertThat(formPairs(requests.get(0)))
                .containsExactlyInAnyOrder(
                        "email=jane%40example.com",
                        "name=Jane+Doe", "metadata%5Border%5D=4711", "metadata%5Bsource%5D=operaton");
        assertThat(historic(instance, "customerId")).isEqualTo("cus_42");
        assertThat(historic(instance, "objectType")).isEqualTo("customer");
        assertThat(historic(instance, "requestId")).isEqualTo("req_cus");
        assertThat(historic(instance, "usedKey")).isEqualTo(expectedKey);
        assertThat(historic(instance, "replayed")).isEqualTo(false);
        assertThat(historic(instance, "httpStatus")).isEqualTo(200);
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    @Test
    void anExplicitIdempotencyKeyWins() {
        WIREMOCK.stubFor(post("/v1/customers").willReturn(aResponse().withBody(CUSTOMER_OK)));

        ProcessInstance instance = start(
                "customer-create-connector",
                "account",
                null,
                "email",
                "jane@example.com",
                "name",
                null,
                "key",
                "order-4711-customer",
                "orderId",
                "4711");
        runJob(instance);

        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/customers"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo("order-4711-customer"));
        assertThat(historic(instance, "usedKey")).isEqualTo("order-4711-customer");
    }

    @Test
    void aDeclinedCardIsABpmnErrorTheModelCatches() {
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse()
                        .withStatus(402)
                        .withHeader("Request-Id", "req_dec")
                        .withBody(CARD_DECLINED)));

        ProcessInstance instance = start(
                "payment-intent-connector", "account", "wm", "amount", 2000, "currency", "EUR", "customer", "cus_42");
        String key = derivedKey(instance, job(instance).getId(), "createPayment");
        runJob(instance);

        assertThat(reached(instance, "rejected")).isEqualTo(1);
        assertThat(reached(instance, "created")).isZero();
        assertThat(historic(instance, "declineMessage"))
                .isEqualTo("Stripe rejected stripe-payment-intent-create on Stripe account 'wm': HTTP 402, type"
                        + " card_error, code card_declined, decline_code insufficient_funds, request req_dec,"
                        + " idempotency key " + key);
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/payment_intents"))))
                .singleElement()
                .satisfies(r -> assertThat(formPairs(r))
                        .containsExactlyInAnyOrder("amount=2000", "currency=eur", "customer=cus_42"));
    }

    @Test
    void aFailureThatIsNoBpmnErrorFailsTheJobAndItsRetryRepeatsTheSameKey() {
        // a revoked API key: Stripe did not start on the request and stores no result for the key, so the retry
        // after the key was replaced is carried out; Stripe would replay a stored failure such as a decline instead
        String unauthorized = "{\"error\":{\"type\":\"authentication_error\"}}";
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse().withStatus(401).withBody(unauthorized)));
        ProcessInstance instance = start("payment-intent-incident", "amount", 2000, "currency", "eur");
        String key = derivedKey(instance, job(instance).getId(), "createPayment");

        assertThatThrownBy(() -> runJob(instance)).hasMessageContaining("Stripe rejected stripe-payment-intent-create");
        Job failed = job(instance);
        assertThat(failed.getRetries()).isEqualTo(2);
        assertThat(failed.getExceptionMessage()).contains("HTTP 401").contains("type authentication_error");

        WIREMOCK.stubFor(post("/v1/payment_intents").willReturn(aResponse().withBody("{\"id\":\"pi_9\"}")));
        runJob(instance);

        List<LoggedRequest> requests = WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/payment_intents")));
        assertThat(requests).hasSize(2);
        assertThat(requests)
                .allSatisfy(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo(key));
        assertThat(historic(instance, "paymentIntentId")).isEqualTo("pi_9");
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    @Test
    void theKeyStaysTheSameAcrossJobRetriesOfAScopeActivity() {
        // a task with a boundary event or with input/output mapping runs in a scope execution that the engine creates
        // anew on every attempt of the job; the key must not follow that id
        String unauthorized = "{\"error\":{\"type\":\"authentication_error\"}}";
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse().withStatus(401).withBody(unauthorized)));
        WIREMOCK.stubFor(
                post("/v1/refunds").willReturn(aResponse().withStatus(401).withBody(unauthorized)));
        ProcessInstance boundary =
                start("payment-intent-connector", "account", "wm", "amount", 2000, "currency", "eur", "customer", null);
        ProcessInstance delegate = start("refund-delegate", "paymentIntent", "pi_1", "charge", null, "amount", null);
        String boundaryKey = derivedKey(boundary, job(boundary).getId(), "createPayment");
        String delegateKey = derivedKey(delegate, job(delegate).getId(), "refund");

        assertThatThrownBy(() -> runJob(boundary)).hasMessageContaining("HTTP 401");
        assertThatThrownBy(() -> runJob(delegate)).hasMessageContaining("HTTP 401");
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse().withBody("{\"id\":\"pi_1\",\"status\":\"requires_payment_method\"}")));
        WIREMOCK.stubFor(post("/v1/refunds").willReturn(aResponse().withBody("{\"id\":\"re_1\"}")));
        runJob(boundary);
        runJob(delegate);

        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/payment_intents"))))
                .hasSize(2)
                .allSatisfy(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo(boundaryKey));
        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/refunds"))))
                .hasSize(2)
                .allSatisfy(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo(delegateKey));
        assertThat(reached(boundary, "created")).isEqualTo(1);
        assertThat(historic(delegate, "stripeId")).isEqualTo("re_1");
    }

    @Test
    void twoProcessInstancesWithTheSameParametersGetDifferentKeys() {
        // the key names the job too, so two instances never share one, which a key of the activity alone would allow;
        // loops, multi-instance activities and parallel branches are StripeKeyCollisionTest's
        WIREMOCK.stubFor(post("/v1/customers").willReturn(aResponse().withBody(CUSTOMER_OK)));
        ProcessInstance first = start(
                "customer-create-connector",
                "account",
                null,
                "email",
                "a@b.c",
                "name",
                null,
                "key",
                null,
                "orderId",
                "1");
        ProcessInstance second = start(
                "customer-create-connector",
                "account",
                null,
                "email",
                "a@b.c",
                "name",
                null,
                "key",
                null,
                "orderId",
                "1");
        runJob(first);
        runJob(second);

        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/customers"))))
                .extracting(r -> r.getHeader("Idempotency-Key"))
                .doesNotHaveDuplicates()
                .hasSize(2);
    }

    @Test
    void aMisspelledParameterFailsTheTaskAndNothingIsSent() {
        ProcessInstance instance = start("unknown-parameter");

        assertThatThrownBy(() -> runJob(instance))
                .hasMessageContaining("stripe-refund-create: unknown parameter 'ammount'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void anUnknownAccountFailsTheTaskAndNothingIsSent() {
        ProcessInstance instance = start(
                "customer-create-connector",
                "account",
                "nope",
                "email",
                "jane@example.com",
                "name",
                null,
                "key",
                null,
                "orderId",
                "1");

        assertThatThrownBy(() -> runJob(instance))
                .hasMessageContaining("Unknown Stripe account in parameter 'account'; configured accounts: [wm, mock]");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void theDelegateWritesPrefixedVariablesAndKeepsTheClientSecretOutUnlessAsked() {
        String body = "{\"id\":\"pi_5\",\"object\":\"payment_intent\",\"status\":\"requires_payment_method\","
                + "\"amount\":1500,\"client_secret\":\"pi_5_secret_abc\",\"livemode\":false,\"metadata\":{}}";
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse().withHeader("Request-Id", "req_pi").withBody(body)));

        ProcessInstance plain = start(
                "payment-intent-delegate",
                "account",
                "wm",
                "amount",
                1500,
                "currency",
                "eur",
                "description",
                "Order 1",
                "includeSecret",
                false,
                "includeJson",
                false);
        String plainKey = derivedKey(plain, job(plain).getId(), "createPayment");
        runJob(plain);
        assertThat(historic(plain, "piId")).isEqualTo("pi_5");
        assertThat(historic(plain, "piStatus")).isEqualTo("requires_payment_method");
        assertThat(historic(plain, "piAmount")).isEqualTo(1500L);
        assertThat(historic(plain, "piLivemode")).isEqualTo(false);
        assertThat(historic(plain, "piRequestId")).isEqualTo("req_pi");
        assertThat(historic(plain, "piIdempotencyKey")).isEqualTo(plainKey);
        assertThat(historic(plain, "piHttpStatus")).isEqualTo(200);
        assertThat(historic(plain, "piIdempotentReplayed")).isEqualTo(false);
        assertThat(historic(plain, "piClientSecret")).isNull();
        assertThat(historic(plain, "piResponseJson")).isNull();
        assertThat(historic(plain, "piMetadata"))
                .as("nested objects are not variables")
                .isNull();

        ProcessInstance full = start(
                "payment-intent-delegate",
                "account",
                "wm",
                "amount",
                1500,
                "currency",
                "eur",
                "description",
                "Order 1",
                "includeSecret",
                true,
                "includeJson",
                true);
        runJob(full);
        assertThat(historic(full, "piClientSecret")).isEqualTo("pi_5_secret_abc");
        String withoutSecret = "{\"id\":\"pi_5\",\"object\":\"payment_intent\",\"status\":\"requires_payment_method\","
                + "\"amount\":1500,\"livemode\":false,\"metadata\":{}}";
        assertThat(historic(full, "piResponseJson"))
                .as("the stored answer never carries the client secret; only clientSecret does, on request")
                .isEqualTo(withoutSecret);

        ProcessInstance jsonOnly = start(
                "payment-intent-delegate",
                "account",
                "wm",
                "amount",
                1500,
                "currency",
                "eur",
                "description",
                "Order 1",
                "includeSecret",
                false,
                "includeJson",
                true);
        runJob(jsonOnly);
        assertThat(historic(jsonOnly, "piClientSecret")).isNull();
        assertThat(historic(jsonOnly, "piResponseJson")).isEqualTo(withoutSecret);
        assertThat(engine.getHistoryService()
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(jsonOnly.getId())
                        .list())
                .noneSatisfy(v -> assertThat(String.valueOf(v.getValue())).contains("pi_5_secret_abc"));
    }

    @Test
    void aWriteThatRunsInNoJobIsRefusedAndNothingIsSent() {
        // without an asynchronous continuation a failure rolls the transaction back and the repeat could not be told
        // apart from a new pass, so no key is derived and the call fails before anything reaches Stripe
        assertThatThrownBy(() -> start("customer-create-sync"))
                .hasMessageContaining("stripe-customer-create: the call does not run in a job")
                .hasMessageContaining("operaton:asyncBefore")
                .hasMessageContaining("or set the parameter 'idempotencyKey'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aDelegateRejectsAMisspelledInputParameterAndReadsNoOtherVariable() {
        // "amount" is a process variable but no input parameter: a delegate must not pick it up as a partial refund
        ProcessInstance typo = start("refund-delegate-typo", "amount", 100);

        assertThatThrownBy(() -> runJob(typo))
                .hasMessageContaining("stripe-refund-create: unknown parameter 'ammount'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aResultTooLongForAStringVariableFailsLoudlyAndLeavesNoPartialResult() {
        WIREMOCK.stubFor(post("/v1/payment_intents")
                .willReturn(aResponse().withBody("{\"id\":\"pi_6\",\"description\":\"" + "x".repeat(2001) + "\"}")));
        ProcessInstance instance = start(
                "payment-intent-delegate",
                "account",
                "wm",
                "amount",
                1500,
                "currency",
                "eur",
                "description",
                "Order 1",
                "includeSecret",
                false,
                "includeJson",
                false);

        assertThatThrownBy(() -> runJob(instance))
                .hasMessageContaining(
                        "the result 'description' has 2001 characters, more than the string-variable-limit"
                                + " of 2000, so the engine cannot store it as the variable 'piDescription'");
        assertThat(engine.getRuntimeService()
                        .createVariableInstanceQuery()
                        .processInstanceIdIn(instance.getId())
                        .variableName("piId")
                        .count())
                .isZero();
        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/payment_intents"))))
                .hasSize(1);
    }

    @Test
    void theRefundDelegateSendsTheDocumentedFormAndRefusesAmbiguousInput() {
        WIREMOCK.stubFor(post("/v1/refunds")
                .willReturn(aResponse().withBody("{\"id\":\"re_1\",\"object\":\"refund\",\"status\":\"succeeded\"}")));

        ProcessInstance ok = start("refund-delegate", "paymentIntent", null, "charge", "ch_1", "amount", 1500);
        runJob(ok);
        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/refunds"))))
                .singleElement()
                .satisfies(r -> assertThat(r.getBodyAsString())
                        .isEqualTo("charge=ch_1&amount=1500&reason=requested_by_customer"));
        assertThat(historic(ok, "stripeId")).isEqualTo("re_1");
        assertThat(historic(ok, "stripeStatus")).isEqualTo("succeeded");

        ProcessInstance both = start("refund-delegate", "paymentIntent", "pi_1", "charge", "ch_1", "amount", null);
        assertThatThrownBy(() -> runJob(both))
                .hasMessageContaining("exactly one of the parameters 'paymentIntent' and 'charge' is required");
        assertThat(WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/refunds"))))
                .hasSize(1);
    }

    @Test
    void aProcessAgainstStripeMockCreatesAPaymentIntent() {
        ProcessInstance instance = start(
                "payment-intent-connector", "account", "mock", "amount", 2500, "currency", "eur", "customer", null);
        runJob(instance);

        assertThat(historic(instance, "paymentIntentId")).asString().startsWith("pi_");
        assertThat(historic(instance, "paymentStatus")).isEqualTo("requires_payment_method");
        assertThat(reached(instance, "created")).isEqualTo(1);
    }
}
