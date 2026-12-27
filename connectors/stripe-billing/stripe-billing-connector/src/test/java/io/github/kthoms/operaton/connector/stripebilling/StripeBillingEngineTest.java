/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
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
 * The connectors and delegates run from BPMN in an embedded engine (H2), in three rounds: the happy paths, bad input,
 * and provider failures (declines, 404, throttling, 5xx) with the retry of the job. WireMock plays the unhappy
 * Stripe, stripe-mock the real API surface; both are wired in operaton.cfg.xml as the accounts {@code wm} and {@code
 * mock}.
 */
class StripeBillingEngineTest {

    // referencing the stubs here starts them, and publishes their ports, before the engine below is built
    private static final WireMockServer WIREMOCK = StripeStubs.WIREMOCK;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    private static final String SUBSCRIPTION_OK =
            "{\"id\":\"sub_42\",\"object\":\"subscription\",\"status\":\"trialing\"}";
    private static final String CARD_DECLINED =
            "{\"error\":{\"type\":\"card_error\",\"code\":\"card_declined\",\"decline_code\":\"insufficient_funds\","
                    + "\"message\":\"Your card was declined.\"}}";
    private static final String UNAUTHORIZED = "{\"error\":{\"type\":\"authentication_error\"}}";

    @BeforeEach
    void deployProcesses() {
        WIREMOCK.resetAll();
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("stripe-billing-test")
                .addClasspathResource("bpmn/subscription-create-connector.bpmn")
                .addClasspathResource("bpmn/subscription-update-connector.bpmn")
                .addClasspathResource("bpmn/subscription-cancel-at-period-end-connector.bpmn")
                .addClasspathResource("bpmn/subscription-cancel-delegate.bpmn")
                .addClasspathResource("bpmn/subscription-cancel-incident.bpmn")
                .addClasspathResource("bpmn/subscription-cancel-errors.bpmn")
                .addClasspathResource("bpmn/payment-intent-capture-errors.bpmn")
                .addClasspathResource("bpmn/payment-intent-capture-incident.bpmn")
                .addClasspathResource("bpmn/payment-intent-cancel-delegate.bpmn")
                .addClasspathResource("bpmn/payout-create-delegate.bpmn")
                .addClasspathResource("bpmn/payout-create-sync.bpmn")
                .addClasspathResource("bpmn/unknown-parameter.bpmn")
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

    private static List<LoggedRequest> posts(String path) {
        return WIREMOCK.findAll(postRequestedFor(urlEqualTo(path)));
    }

    // ---- round 1: happy paths -------------------------------------------------------------------------------

    @Test
    void theConnectorCreatesASubscriptionAndMapsTheResults() {
        WIREMOCK.stubFor(post("/v1/subscriptions")
                .willReturn(aResponse().withHeader("Request-Id", "req_sub").withBody(SUBSCRIPTION_OK)));

        ProcessInstance instance = start(
                "subscription-create-connector",
                "account",
                null,
                "customer",
                "cus_7",
                "priceId",
                "price_basic",
                "quantity",
                2,
                "trialDays",
                14,
                "key",
                null,
                "orderId",
                "4711");
        String expectedKey = derivedKey(instance, job(instance).getId(), "createSubscription");
        runJob(instance);

        List<LoggedRequest> requests = posts("/v1/subscriptions");
        assertThat(requests).hasSize(1);
        assertThat(requests.get(0).getHeader("Idempotency-Key")).isEqualTo(expectedKey);
        assertThat(requests.get(0).getHeader("Authorization")).isEqualTo("Bearer " + TestAccounts.API_KEY);
        assertThat(formPairs(requests.get(0)))
                .containsExactlyInAnyOrder(
                        "customer=cus_7",
                        "items%5B0%5D%5Bprice%5D=price_basic",
                        "items%5B0%5D%5Bquantity%5D=2",
                        "trial_period_days=14",
                        "metadata%5Border%5D=4711");
        assertThat(historic(instance, "subscriptionId")).isEqualTo("sub_42");
        assertThat(historic(instance, "subscriptionStatus")).isEqualTo("trialing");
        assertThat(historic(instance, "requestId")).isEqualTo("req_sub");
        assertThat(historic(instance, "usedKey")).isEqualTo(expectedKey);
        assertThat(historic(instance, "replayed")).isEqualTo(false);
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    @Test
    void anExplicitIdempotencyKeyWins() {
        WIREMOCK.stubFor(post("/v1/subscriptions").willReturn(aResponse().withBody(SUBSCRIPTION_OK)));

        ProcessInstance instance = start(
                "subscription-create-connector",
                "account",
                null,
                "customer",
                "cus_7",
                "priceId",
                "price_basic",
                "quantity",
                1,
                "trialDays",
                null,
                "key",
                "order-4711-subscription",
                "orderId",
                "4711");
        runJob(instance);

        assertThat(posts("/v1/subscriptions"))
                .singleElement()
                .satisfies(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo("order-4711-subscription"));
        assertThat(historic(instance, "usedKey")).isEqualTo("order-4711-subscription");
    }

    @Test
    void theUpdateConnectorChangesTheQuantityWithProrationAndIsKeyed() {
        WIREMOCK.stubFor(post("/v1/subscriptions/sub_42")
                .willReturn(aResponse().withBody("{\"id\":\"sub_42\",\"status\":\"active\"}")));

        ProcessInstance instance = start(
                "subscription-update-connector",
                "account",
                null,
                "subscriptionId",
                "sub_42",
                "proration",
                "none",
                "itemId",
                "si_9",
                "quantity",
                5);
        String key = derivedKey(instance, job(instance).getId(), "updateSubscription");
        runJob(instance);

        assertThat(posts("/v1/subscriptions/sub_42")).singleElement().satisfies(r -> {
            assertThat(r.getHeader("Idempotency-Key")).isEqualTo(key);
            assertThat(formPairs(r))
                    .containsExactlyInAnyOrder(
                            "items%5B0%5D%5Bid%5D=si_9", "items%5B0%5D%5Bquantity%5D=5", "proration_behavior=none");
        });
        assertThat(historic(instance, "subscriptionStatus")).isEqualTo("active");
    }

    @Test
    void cancelAtPeriodEndSetsTheFlagAndCancelNowIsADeleteWithoutAKey() {
        WIREMOCK.stubFor(post("/v1/subscriptions/sub_42")
                .willReturn(aResponse().withBody("{\"id\":\"sub_42\",\"cancel_at_period_end\":true}")));
        ProcessInstance later =
                start("subscription-cancel-at-period-end-connector", "account", null, "subscriptionId", "sub_42");
        runJob(later);
        assertThat(posts("/v1/subscriptions/sub_42"))
                .singleElement()
                .satisfies(r -> assertThat(r.getBodyAsString()).isEqualTo("cancel_at_period_end=true"));
        assertThat(historic(later, "cancelAtPeriodEnd")).isEqualTo(true);

        WIREMOCK.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_42"))
                .willReturn(aResponse().withBody("{\"id\":\"sub_42\",\"status\":\"canceled\"}")));
        ProcessInstance now =
                start("subscription-cancel-delegate", "account", "wm", "subscriptionId", "sub_42", "invoiceNow", true);
        assertThat(job(now)).as("a DELETE needs no job").isNull();
        WIREMOCK.verify(deleteRequestedFor(urlEqualTo("/v1/subscriptions/sub_42?invoice_now=true"))
                .withoutHeader("Idempotency-Key"));
        assertThat(historic(now, "subStatus")).isEqualTo("canceled");
        assertThat(historic(now, "subId")).isEqualTo("sub_42");
    }

    @Test
    void thePayoutDelegateSendsAWholeMinorUnitAmountAndLowerCaseCurrency() {
        WIREMOCK.stubFor(post("/v1/payouts")
                .willReturn(aResponse()
                        .withBody("{\"id\":\"po_1\",\"object\":\"payout\",\"status\":\"pending\",\"amount\":125000}")));

        ProcessInstance instance = start(
                "payout-create-delegate",
                "account",
                "wm",
                "amount",
                125000L,
                "currency",
                "EUR",
                "description",
                "Weekly",
                "includeJson",
                false);
        String key = derivedKey(instance, job(instance).getId(), "createPayout");
        runJob(instance);

        assertThat(posts("/v1/payouts")).singleElement().satisfies(r -> {
            assertThat(r.getBodyAsString()).isEqualTo("amount=125000&currency=eur&description=Weekly");
            assertThat(r.getHeader("Idempotency-Key")).isEqualTo(key);
        });
        assertThat(historic(instance, "poId")).isEqualTo("po_1");
        assertThat(historic(instance, "poStatus")).isEqualTo("pending");
        assertThat(historic(instance, "poAmount")).isEqualTo(125000L);
        assertThat(historic(instance, "poIdempotencyKey")).isEqualTo(key);
        assertThat(historic(instance, "poResponseJson")).isNull();
    }

    @Test
    void theCancelDelegateKeepsTheClientSecretOutUnlessAskedFor() {
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_5/cancel")
                .willReturn(aResponse()
                        .withBody("{\"id\":\"pi_5\",\"object\":\"payment_intent\",\"status\":\"canceled\","
                                + "\"cancellation_reason\":\"duplicate\",\"client_secret\":\"pi_5_secret_abc\"}")));

        ProcessInstance plain = start(
                "payment-intent-cancel-delegate",
                "account",
                "wm",
                "paymentIntentId",
                "pi_5",
                "reason",
                "duplicate",
                "includeSecret",
                false);
        runJob(plain);
        assertThat(posts("/v1/payment_intents/pi_5/cancel")).hasSize(1);
        assertThat(posts("/v1/payment_intents/pi_5/cancel").get(0).getBodyAsString())
                .isEqualTo("cancellation_reason=duplicate");
        assertThat(historic(plain, "piStatus")).isEqualTo("canceled");
        assertThat(historic(plain, "piCancellationReason")).isEqualTo("duplicate");
        assertThat(historic(plain, "piClientSecret")).isNull();

        ProcessInstance secret = start(
                "payment-intent-cancel-delegate",
                "account",
                "wm",
                "paymentIntentId",
                "pi_5",
                "reason",
                null,
                "includeSecret",
                true);
        runJob(secret);
        assertThat(historic(secret, "piClientSecret")).isEqualTo("pi_5_secret_abc");
    }

    @Test
    void aPartialCaptureAgainstStripeMockRunsEndToEnd() {
        ProcessInstance instance = start(
                "payment-intent-capture-errors",
                "account",
                "mock",
                "paymentIntentId",
                "pi_123",
                "amountToCapture",
                1500);
        runJob(instance);

        assertThat(historic(instance, "captured")).isNotNull();
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    @Test
    void aSubscriptionAgainstStripeMockRunsEndToEnd() {
        ProcessInstance instance = start(
                "subscription-create-connector",
                "account",
                "mock",
                "customer",
                "cus_7",
                "priceId",
                "price_basic",
                "quantity",
                1,
                "trialDays",
                7,
                "key",
                null,
                "orderId",
                "1");
        runJob(instance);

        assertThat(historic(instance, "subscriptionId")).asString().startsWith("sub_");
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    // ---- round 2: bad input ---------------------------------------------------------------------------------

    @Test
    void aWriteThatRunsInNoJobIsRefusedAndNothingIsSent() {
        assertThatThrownBy(() -> start("payout-create-sync", "account", "wm"))
                .hasMessageContaining("stripe-billing-payout-create: the call does not run in a job")
                .hasMessageContaining("operaton:asyncBefore")
                .hasMessageContaining("or set the parameter 'idempotencyKey'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aMisspelledInputParameterFailsTheTaskAndNothingIsSent() {
        ProcessInstance typo = start("unknown-parameter");

        assertThatThrownBy(() -> runJob(typo))
                .hasMessageContaining("stripe-billing-payout-create: unknown parameter 'ammount'");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    @Test
    void aBadAmountAndACurrencyThatIsNoCodeFailBeforeAnythingIsSent() {
        ProcessInstance zero = start(
                "payout-create-delegate",
                "account",
                "wm",
                "amount",
                0,
                "currency",
                "eur",
                "description",
                "x",
                "includeJson",
                false);
        assertThatThrownBy(() -> runJob(zero)).hasMessageContaining("must be greater than zero");
        ProcessInstance badCurrency = start(
                "payout-create-delegate",
                "account",
                "wm",
                "amount",
                5,
                "currency",
                "euros",
                "description",
                "x",
                "includeJson",
                false);
        assertThatThrownBy(() -> runJob(badCurrency)).hasMessageContaining("three letter ISO 4217 currency code");
        assertThat(WIREMOCK.getAllServeEvents()).isEmpty();
    }

    // ---- round 3: provider failures -------------------------------------------------------------------------

    @Test
    void aDeclinedCaptureIsTheBpmnErrorTheModelCatches() {
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_1/capture")
                .willReturn(aResponse()
                        .withStatus(402)
                        .withHeader("Request-Id", "req_dec")
                        .withBody(CARD_DECLINED)));

        ProcessInstance instance = start(
                "payment-intent-capture-errors", "account", "wm", "paymentIntentId", "pi_1", "amountToCapture", 900);
        String key = derivedKey(instance, job(instance).getId(), "capturePayment");
        runJob(instance);

        assertThat(reached(instance, "rejectedCard")).isEqualTo(1);
        assertThat(reached(instance, "end")).isZero();
        assertThat(historic(instance, "errorMessage"))
                .isEqualTo("Stripe rejected stripe-billing-payment-intent-capture on Stripe account 'wm': HTTP 402,"
                        + " type card_error, code card_declined, decline_code insufficient_funds, request req_dec,"
                        + " idempotency key " + key);
        assertThat(engine.getRuntimeService().createIncidentQuery().count()).isZero();
        assertThat(posts("/v1/payment_intents/pi_1/capture"))
                .singleElement()
                .satisfies(r -> assertThat(r.getBodyAsString()).isEqualTo("amount_to_capture=900"));
    }

    @Test
    void anInvalidRequestAndANotFoundAreTheirOwnBpmnErrors() {
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_gone/capture")
                .willReturn(aResponse()
                        .withStatus(404)
                        .withBody("{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"resource_missing\"}}")));
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_done/capture")
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("{\"error\":{\"type\":\"invalid_request_error\","
                                + "\"code\":\"payment_intent_unexpected_state\"}}")));

        ProcessInstance gone = start(
                "payment-intent-capture-errors",
                "account",
                "wm",
                "paymentIntentId",
                "pi_gone",
                "amountToCapture",
                null);
        runJob(gone);
        assertThat(reached(gone, "rejectedUnknown")).isEqualTo(1);

        ProcessInstance done = start(
                "payment-intent-capture-errors",
                "account",
                "wm",
                "paymentIntentId",
                "pi_done",
                "amountToCapture",
                null);
        runJob(done);
        assertThat(reached(done, "rejectedInvalid")).isEqualTo(1);
        assertThat(historic(done, "errorMessage")).asString().contains("code payment_intent_unexpected_state");
    }

    @Test
    void aFailureThatIsNoBpmnErrorFailsTheJobAndItsRetryRepeatsTheSameKey() {
        // a revoked API key: not selectable as a BPMN error, so the job fails; its retry must carry the same key
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_2/capture")
                .willReturn(aResponse().withStatus(401).withBody(UNAUTHORIZED)));
        ProcessInstance instance = start("payment-intent-capture-incident", "account", "wm", "paymentIntentId", "pi_2");
        String key = derivedKey(instance, job(instance).getId(), "capturePayment");

        assertThatThrownBy(() -> runJob(instance))
                .hasMessageContaining("Stripe rejected stripe-billing-payment-intent-capture");
        Job failed = job(instance);
        assertThat(failed.getRetries()).isEqualTo(2);
        assertThat(failed.getExceptionMessage()).contains("HTTP 401").contains("type authentication_error");

        WIREMOCK.stubFor(post("/v1/payment_intents/pi_2/capture")
                .willReturn(aResponse().withBody("{\"id\":\"pi_2\",\"status\":\"succeeded\"}")));
        runJob(instance);

        assertThat(posts("/v1/payment_intents/pi_2/capture"))
                .hasSize(2)
                .allSatisfy(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo(key));
        assertThat(historic(instance, "captured")).isEqualTo("succeeded");
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    @Test
    void aJobRetryOfACancelNowAfterALostAnswerSucceeds() {
        // Stripe cancelled sub_9, but the answer never arrived (5xx on every attempt): the job fails; its retry
        // sends the DELETE again, is answered 404, reads the subscription and finds it cancelled
        WIREMOCK.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_9"))
                .willReturn(aResponse().withStatus(500).withBody("{\"error\":{\"type\":\"api_error\"}}")));
        ProcessInstance instance = start("subscription-cancel-incident", "account", "wm", "subscriptionId", "sub_9");

        assertThatThrownBy(() -> runJob(instance)).hasMessageContaining("HTTP 500");
        assertThat(job(instance).getRetries()).isEqualTo(2);

        WIREMOCK.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_9"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withBody("{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"resource_missing\"}}")));
        WIREMOCK.stubFor(get(urlEqualTo("/v1/subscriptions/sub_9"))
                .willReturn(aResponse().withBody("{\"id\":\"sub_9\",\"status\":\"canceled\"}")));
        runJob(instance);

        assertThat(historic(instance, "cancelled")).isEqualTo("canceled");
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    private static void stubRefusedCancelAndReadAnswer(String id, int readStatus) {
        WIREMOCK.stubFor(delete(urlPathEqualTo("/v1/subscriptions/" + id))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withBody("{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"resource_missing\"}}")));
        WIREMOCK.stubFor(get(urlEqualTo("/v1/subscriptions/" + id))
                .willReturn(aResponse()
                        .withStatus(readStatus)
                        .withBody("{\"error\":{\"type\":\"invalid_request_error\",\"code\":\"resource_missing\"}}")));
    }

    @Test
    void aCancelNowRefusedWithNotFoundWhoseReadIsNotFoundToIsTheBpmnErrorTheModelCatches() {
        stubRefusedCancelAndReadAnswer("sub_gone", 404);

        ProcessInstance instance = start(
                "subscription-cancel-errors",
                "account",
                "wm",
                "subscriptionId",
                "sub_gone",
                "bpmnErrorOn",
                "NOT_FOUND");
        runJob(instance);

        assertThat(reached(instance, "rejectedUnknown")).isEqualTo(1);
        assertThat(historic(instance, "errorMessage")).asString().contains("HTTP 404");
    }

    @Test
    void aCancelNowRefusedWithNotFoundAndNoBpmnErrorIsAnIncidentNamingTheDelete() {
        stubRefusedCancelAndReadAnswer("sub_gone", 404);

        ProcessInstance instance =
                start("subscription-cancel-errors", "account", "wm", "subscriptionId", "sub_gone", "bpmnErrorOn", null);

        assertThatThrownBy(() -> runJob(instance))
                .hasMessageContaining("HTTP 404")
                .hasMessageContaining("stripe-billing-subscription-cancel");
        assertThat(WIREMOCK.findAll(deleteRequestedFor(urlPathEqualTo("/v1/subscriptions/sub_gone"))))
                .hasSize(1);
        assertThat(reached(instance, "rejectedUnknown")).isZero();
    }

    @Test
    void aServerErrorIsRetriedInsideTheCallWithTheSameKeyThenBecomesAnIncidentAndItsJobRetryAgainRepeatsTheKey() {
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_3/capture")
                .willReturn(aResponse().withStatus(503).withBody("{\"error\":{\"type\":\"api_error\"}}")));
        ProcessInstance instance = start("payment-intent-capture-incident", "account", "wm", "paymentIntentId", "pi_3");
        String key = derivedKey(instance, job(instance).getId(), "capturePayment");

        assertThatThrownBy(() -> runJob(instance)).hasMessageContaining("HTTP 503");
        // max-retries 2: the first attempt and two retries, all with the key of the job
        assertThat(posts("/v1/payment_intents/pi_3/capture")).hasSize(3);

        WIREMOCK.stubFor(post("/v1/payment_intents/pi_3/capture")
                .willReturn(aResponse().withBody("{\"id\":\"pi_3\",\"status\":\"succeeded\"}")));
        runJob(instance);

        assertThat(posts("/v1/payment_intents/pi_3/capture"))
                .hasSize(4)
                .allSatisfy(r -> assertThat(r.getHeader("Idempotency-Key")).isEqualTo(key));
        assertThat(reached(instance, "end")).isEqualTo(1);
    }

    @Test
    void aThrottledCallHonoursACappedRetryAfter() {
        // Retry-After 1 s is within max-retry-wait (1 s): retried once, same key
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_4/capture")
                .inScenario("throttle")
                .whenScenarioStateIs("Started")
                .willSetStateTo("done")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "1")
                        .withBody("{\"error\":{\"type\":\"rate_limit_error\"}}")));
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_4/capture")
                .inScenario("throttle")
                .whenScenarioStateIs("done")
                .willReturn(aResponse().withBody("{\"id\":\"pi_4\",\"status\":\"succeeded\"}")));
        ProcessInstance instance = start("payment-intent-capture-incident", "account", "wm", "paymentIntentId", "pi_4");
        runJob(instance);

        assertThat(posts("/v1/payment_intents/pi_4/capture")).hasSize(2);
        assertThat(posts("/v1/payment_intents/pi_4/capture").stream()
                        .map(r -> r.getHeader("Idempotency-Key"))
                        .distinct())
                .hasSize(1);
        assertThat(reached(instance, "end")).isEqualTo(1);

        // a Retry-After beyond the cap is not waited for: one attempt, an incident-bound failure
        WIREMOCK.stubFor(post("/v1/payment_intents/pi_5/capture")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "3600")
                        .withBody("{\"error\":{\"type\":\"rate_limit_error\"}}")));
        ProcessInstance capped = start("payment-intent-capture-incident", "account", "wm", "paymentIntentId", "pi_5");
        assertThatThrownBy(() -> runJob(capped)).hasMessageContaining("HTTP 429");
        assertThat(posts("/v1/payment_intents/pi_5/capture")).hasSize(1);
    }

    @Test
    void aTransientServerErrorOnCancelNowIsRetriedAsADeleteWithoutAKey() {
        WIREMOCK.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_8"))
                .inScenario("flaky")
                .whenScenarioStateIs("Started")
                .willSetStateTo("up")
                .willReturn(aResponse().withStatus(502).withBody("{}")));
        WIREMOCK.stubFor(delete(urlPathEqualTo("/v1/subscriptions/sub_8"))
                .inScenario("flaky")
                .whenScenarioStateIs("up")
                .willReturn(aResponse().withBody("{\"id\":\"sub_8\",\"status\":\"canceled\"}")));

        ProcessInstance instance =
                start("subscription-cancel-delegate", "account", "wm", "subscriptionId", "sub_8", "invoiceNow", null);

        assertThat(historic(instance, "subStatus")).isEqualTo("canceled");
        assertThat(WIREMOCK.findAll(deleteRequestedFor(urlPathEqualTo("/v1/subscriptions/sub_8"))))
                .hasSize(2)
                .allSatisfy(r -> assertThat(r.containsHeader("Idempotency-Key")).isFalse());
    }

    @Test
    void twoInstancesWithTheSameParametersGetDifferentKeys() {
        WIREMOCK.stubFor(post("/v1/subscriptions").willReturn(aResponse().withBody(SUBSCRIPTION_OK)));
        Object[] args = {
            "account",
            null,
            "customer",
            "cus_7",
            "priceId",
            "p",
            "quantity",
            1,
            "trialDays",
            null,
            "key",
            null,
            "orderId",
            "1"
        };
        ProcessInstance first = start("subscription-create-connector", args);
        ProcessInstance second = start("subscription-create-connector", args);
        runJob(first);
        runJob(second);

        assertThat(posts("/v1/subscriptions"))
                .extracting(r -> r.getHeader("Idempotency-Key"))
                .doesNotHaveDuplicates()
                .hasSize(2);
    }
}
