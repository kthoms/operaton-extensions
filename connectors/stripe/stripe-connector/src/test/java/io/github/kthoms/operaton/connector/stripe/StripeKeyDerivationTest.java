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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.stripe.KeyProbe.Call;
import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * The class-level check of the derived idempotency key, in a real embedded engine.
 *
 * <ul>
 *   <li>Every shape of repeated call inside one job (multi-instance, loop, call activities, a process a delegate
 *       starts, a signal that continues several instances, a timer start) yields (i) pairwise distinct keys and (ii)
 *       the same keys when the failed job runs again.
 *   <li>The plain case (a call in the job's own process instance, a parent of it or an instance the job created)
 *       with US-ASCII ids sends exactly the key of version 0.2.0, computed here by {@link #v020Key} (a copy of the
 *       0.2.0 code), so a job that failed before an upgrade retries with the same key and Stripe does not carry the
 *       write out twice.
 *   <li>A key with a character outside US-ASCII is sent as the SHA-256 of its text: 0.2.0 sent each Latin-1 letter
 *       as {@code ?}, so ids differing only in such letters collided.
 *   <li>(iii) A receiver of a signal keeps its key when another receiver is delivered before it in the retry (0.2.0
 *       counted all receivers in one counter, so their keys shifted).
 * </ul>
 */
class StripeKeyDerivationTest {

    // referencing the stubs starts them, and publishes their ports, before the engine below is built
    private static final Object STUBS = StripeStubs.WIREMOCK;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeEach
    void deploy() {
        KeyProbe.reset(false);
        Deployment deployment = engine.getRepositoryService()
                .createDeployment()
                .name("stripe-key-derivation")
                .addClasspathResource("bpmn/key-derive-mi-task.bpmn")
                .addClasspathResource("bpmn/key-derive-mi-seq.bpmn")
                .addClasspathResource("bpmn/key-derive-signal-twins.bpmn")
                .addClasspathResource("bpmn/key-derive-loop.bpmn")
                .addClasspathResource("bpmn/key-derive-child-send.bpmn")
                .addClasspathResource("bpmn/key-derive-mi-call.bpmn")
                .addClasspathResource("bpmn/key-derive-child-mi.bpmn")
                .addClasspathResource("bpmn/key-derive-call-twice.bpmn")
                .addClasspathResource("bpmn/key-derive-signal-waiter.bpmn")
                .addClasspathResource("bpmn/key-derive-signal-thrower.bpmn")
                .addClasspathResource("bpmn/key-derive-signal-mixed.bpmn")
                .addClasspathResource("bpmn/key-derive-timer.bpmn")
                .addClasspathResource("bpmn/key-derive-parent-of-async.bpmn")
                .addClasspathResource("bpmn/key-derive-child-async.bpmn")
                .addClasspathResource("bpmn/key-derive-start-root.bpmn")
                .addClasspathResource("bpmn/key-derive-latin1.bpmn")
                .addClasspathResource("bpmn/key-nonascii-cyrillic.bpmn")
                .addClasspathResource("bpmn/key-nonascii-umlaut.bpmn")
                .addClasspathResource("bpmn/key-connector-umlaut-pair.bpmn")
                .addClasspathResource("bpmn/key-connector-mi.bpmn")
                .deploy();
        engine.manageDeployment(deployment);
    }

    @AfterEach
    void cleanUp() {
        KeyProbe.reset(false);
    }

    // ---------------------------------------------------------------- the 0.2.0 derivation, the oracle

    /**
     * The key version 0.2.0 sent: a verbatim copy of {@code CallContext.idempotencyKey()} at the tag {@code
     * connectors/stripe/v0.2.0} ({@code git show connectors/stripe/v0.2.0:connectors/stripe/stripe-connector/src/main/
     * java/io/github/kthoms/operaton/connector/stripe/internal/CallContext.java}, lines 118-133), with the record
     * components as parameters.
     */
    private static String v020Key(String processInstanceId, String jobId, String activityId, int pass) {
        String key = "operaton-" + (processInstanceId == null ? "" : processInstanceId + "-") + jobId + "-" + activityId
                + "-" + pass;
        if (key.length() <= 255) {
            return key;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "operaton-sha256-" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    /**
     * The keys 0.2.0 sent for the calls of one run, as on the wire: the job's process instance, the job, the activity
     * and the pass, which 0.2.0 counted per activity over every call of the run ({@code ofActivity}, lines 85-99 at
     * the tag).
     */
    private static List<String> v020Keys(Job job, List<Call> calls) {
        Map<String, Integer> passes = new HashMap<>();
        List<String> keys = new ArrayList<>();
        for (Call call : calls) {
            int pass = passes.merge(call.activityId(), 1, Integer::sum);
            keys.add(onTheWire(v020Key(job.getProcessInstanceId(), job.getId(), call.activityId(), pass)));
        }
        return keys;
    }

    /**
     * What java.net.http writes for a header value on HTTP/1.1, the version the client uses: one US-ASCII byte per
     * character, {@code ?} for a character it cannot map (JDK {@code jdk.internal.net.http.Http1Request}, {@code
     * hs.getBytes(US_ASCII)}). The key Stripe received from 0.2.0.
     */
    private static String onTheWire(String key) {
        return new String(key.getBytes(StandardCharsets.US_ASCII), StandardCharsets.US_ASCII);
    }

    // ---------------------------------------------------------------- running a job

    /** The one job of a process definition (a timer start event's, or the job of a called child). */
    private static Job timerJobOf(String processKey) {
        return engine.getManagementService()
                .createJobQuery()
                .processDefinitionKey(processKey)
                .singleResult();
    }

    private static Job asyncJobOf(String processKey) {
        return engine.getManagementService()
                .createJobQuery()
                .processInstanceId(engine.getRuntimeService()
                        .startProcessInstanceByKey(processKey)
                        .getId())
                .singleResult();
    }

    /** Runs the job to its planned failure and returns the calls of that run. */
    private static List<Call> failingRun(Job job) {
        KeyProbe.failRuns(true);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("planned failure of the run");
        return KeyProbe.drain();
    }

    /** Runs the same job again, to the end, and returns the calls of that run. */
    private static List<Call> retry(Job job) {
        KeyProbe.failRuns(false);
        engine.getManagementService().executeJob(job.getId());
        return KeyProbe.drain();
    }

    private static List<String> keys(List<Call> calls) {
        return calls.stream().map(Call::key).toList();
    }

    /** Asserts (i) and (ii) and returns the calls of the first run. */
    private static List<Call> assertDistinctAndRepeatable(Job job, int expectedCalls) {
        List<Call> first = failingRun(job);
        assertThat(first).as("calls of the failed run").hasSize(expectedCalls);
        assertThat(new HashSet<>(keys(first)))
                .as("(i) pairwise distinct: %s", keys(first))
                .hasSameSizeAs(first);
        List<Call> second = retry(job);
        assertThat(keys(second)).as("(ii) the retry derives the same keys").isEqualTo(keys(first));
        return first;
    }

    private static Map<String, String> keyByInstance(List<Call> calls) {
        Map<String, String> byInstance = new HashMap<>();
        calls.forEach(c -> byInstance.put(c.instanceId(), c.key()));
        return byInstance;
    }

    private static List<String> startWaiters(int count) {
        List<String> waiters = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            waiters.add(engine.getRuntimeService()
                    .startProcessInstanceByKey("key-derive-signal-waiter")
                    .getId());
        }
        return waiters;
    }

    // ---------------------------------------------------------------- the plain case: the key of 0.2.0

    /**
     * Rows 1 (parallel multi-instance task), 1b (sequential), 2 (loop), 3 (multi-instance call activity), 4 (a called
     * process with a multi-instance task, called twice) and a root process a delegate starts in the job (whose call
     * counts with the job's own one of the same activity id): all plain with US-ASCII ids, all keyed exactly as 0.2.0
     * keyed them, (i) distinct and (ii) repeated.
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "key-derive-mi-task,3",
        "key-derive-mi-seq,3",
        "key-derive-loop,3",
        "key-derive-mi-call,3",
        "key-derive-call-twice,6",
        "key-derive-start-root,2"
    })
    void aPlainCallSendsTheKeyOfVersion020(String process, int calls) {
        Job job = asyncJobOf(process);
        List<Call> first = assertDistinctAndRepeatable(job, calls);
        assertThat(keys(first))
                .as("the keys as they go on the wire")
                .allSatisfy(k -> assertThat(onTheWire(k)).isEqualTo(k));
        assertThat(keys(first)).as("the keys of 0.2.0").isEqualTo(v020Keys(job, first));
    }

    /**
     * A Latin-1 activity id passed twice in one job: plain, but the key is not US-ASCII, so each pass is sent as the
     * SHA-256 of 0.2.0's key text (UTF-8), distinct per pass and repeated on the retry.
     */
    @Test
    void aPlainCallWithALatin1ActivityIdSendsTheHashOfTheKeyText() {
        Job job = asyncJobOf("key-derive-latin1");
        List<Call> first = assertDistinctAndRepeatable(job, 2);
        String activity = "Kunde_anlegen_f\u00fcr_Gr\u00f6\u00dfe";
        assertThat(keys(first))
                .containsExactly(
                        sha256Key(v020Key(job.getProcessInstanceId(), job.getId(), activity, 1)),
                        sha256Key(v020Key(job.getProcessInstanceId(), job.getId(), activity, 2)));
    }

    private static String sha256Key(String text) {
        try {
            return "operaton-sha256-"
                    + HexFormat.of()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }

    @Test
    void row2LoopBackViaAGatewayKeysSpelledOut() {
        Job job = asyncJobOf("key-derive-loop");
        List<Call> first = assertDistinctAndRepeatable(job, 3);
        String p = "operaton-" + job.getProcessInstanceId() + "-" + job.getId() + "-";
        assertThat(keys(first)).containsExactly(p + "send-1", p + "send-2", p + "send-3");
    }

    @Test
    void aProcessADelegateStartsInTheJobCountsWithTheJobsOwnCalls() {
        Job job = asyncJobOf("key-derive-start-root");
        List<Call> first = assertDistinctAndRepeatable(job, 2);
        assertThat(first.get(0).instanceId())
                .as("the first call runs in the started process")
                .isNotEqualTo(job.getProcessInstanceId());
        String p = "operaton-" + job.getProcessInstanceId() + "-" + job.getId() + "-";
        assertThat(keys(first)).containsExactly(p + "send-1", p + "send-2");
    }

    @Test
    void row6TimerStartInstanceSendsTwice() {
        Job job = timerJobOf("key-derive-timer");
        List<Call> first = assertDistinctAndRepeatable(job, 2);
        assertThat(job.getProcessInstanceId()).isNull();
        assertThat(keys(first))
                .isEqualTo(v020Keys(job, first))
                .containsExactly("operaton-" + job.getId() + "-send-1", "operaton-" + job.getId() + "-send-2");
    }

    /**
     * The job of an asynchronous task inside a called (child) process instance that existed before the job: the call
     * in the child and the call in the parent after the child ended both keep 0.2.0's key, named after the child, the
     * job's own instance.
     */
    @Test
    void aTaskInACalledChildThatExistedBeforeTheJobKeepsTheKeyOfVersion020() {
        String parent = engine.getRuntimeService()
                .startProcessInstanceByKey("key-derive-parent-of-async")
                .getId();
        Job job = timerJobOf("key-derive-child-async");
        assertThat(job.getProcessInstanceId()).as("the job is the child's").isNotEqualTo(parent);
        List<Call> first = assertDistinctAndRepeatable(job, 2);
        assertThat(first).extracting(Call::instanceId).containsExactly(job.getProcessInstanceId(), parent);
        String p = "operaton-" + job.getProcessInstanceId() + "-" + job.getId() + "-";
        assertThat(keys(first)).isEqualTo(v020Keys(job, first)).containsExactly(p + "send-1", p + "after-1");
    }

    // ---------------------------------------------------------------- receivers of a signal: anchored

    @Test
    void row5SignalThrowContinuesThreeInstances() {
        List<String> waiters = startWaiters(3);
        Job job = asyncJobOf("key-derive-signal-thrower");
        List<Call> first = assertDistinctAndRepeatable(job, 3);
        // each receiver is anchored at its own (pre-existing) instance, not counted in the thrower's
        assertThat(keyByInstance(first)).hasSize(3).allSatisfy((instance, key) -> {
            assertThat(waiters).contains(instance);
            assertThat(key).isEqualTo("operaton-" + instance + "-" + job.getId() + "-key-derive-signal-waiter/send-1");
        });
        assertThat(keys(first))
                .as("the documented break: a receiver's key is not the one of 0.2.0")
                .doesNotContainAnyElementsOf(v020Keys(job, first));
    }

    /**
     * (iii) Further waiting instances are started one at a time, the failed job running again after each, until one
     * of them is delivered before one of the original three (the delivery order follows the hash of the subscription
     * ids). From then on, 0.2.0's shared counter would give that original instance the next number and so another key;
     * the derived key stays.
     */
    @Test
    void row5AReceiverDeliveredBeforeTheOriginalsLeavesTheirKeys() {
        List<String> originals = startWaiters(3);
        Job job = asyncJobOf("key-derive-signal-thrower");
        Map<String, String> firstByInstance = keyByInstance(failingRun(job));
        assertThat(firstByInstance).containsOnlyKeys(originals);

        boolean overtaken = false;
        for (int attempt = 0; attempt < 40 && !overtaken; attempt++) {
            startWaiters(1);
            engine.getManagementService().setJobRetries(job.getId(), 3);
            List<Call> run = failingRun(job);
            assertThat(new HashSet<>(keys(run))).as("(i)").hasSameSizeAs(run);
            List<String> order = run.stream().map(Call::instanceId).toList();
            int lastOriginal = originals.stream().mapToInt(order::indexOf).max().orElseThrow();
            overtaken = order.subList(0, lastOriginal).stream().anyMatch(i -> !originals.contains(i));
            assertThat(keyByInstance(run))
                    .as("(iii) the original instances keep their keys (delivery order %s)", order)
                    .containsAllEntriesOf(firstByInstance);
        }
        assertThat(overtaken)
                .as("a later waiting instance was delivered before an original one")
                .isTrue();
    }

    /**
     * A signal continues three waiting instances, and the thrower sends with the same activity id: the thrower's call
     * is plain and keeps 0.2.0's key, whose counter counts the receivers' calls of that activity made before it.
     */
    @Test
    void aPlainCallAfterReceiversOfTheSameActivityKeepsTheCounterOfVersion020() {
        startWaiters(3);
        Job job = asyncJobOf("key-derive-signal-mixed");
        List<Call> first = assertDistinctAndRepeatable(job, 4);
        List<String> instances = first.stream().map(Call::instanceId).toList();
        int own = instances.indexOf(job.getProcessInstanceId());
        assertThat(instances.lastIndexOf(job.getProcessInstanceId()))
                .as("one call of the thrower")
                .isEqualTo(own);
        assertThat(first.get(own).key())
                .isEqualTo(v020Keys(job, first).get(own))
                .endsWith("-send-" + (own + 1));
    }

    /**
     * Two tokens of one waiting instance at the same catch event have the same path; one signal thrown in a job
     * continues both. They are told apart by the pass, in the order the engine delivers to them, which holds while
     * the set of waiting subscriptions is unchanged (asserted here: (i) and (ii)). No id tells the tokens apart across
     * runs (the engine ends their waiting executions on delivery and continues the last one on the instance itself),
     * so a change of that set between the runs can swap them: the documented limit (3) of the derived key.
     */
    @Test
    void row7SignalContinuesTwoTokensOfOneInstance() {
        String waiter = engine.getRuntimeService()
                .startProcessInstanceByKey("key-derive-signal-twins")
                .getId();
        assertThat(engine.getRuntimeService()
                        .createExecutionQuery()
                        .processInstanceId(waiter)
                        .activityId("wait")
                        .count())
                .as("two tokens wait at the same catch event")
                .isEqualTo(2);
        Job job = asyncJobOf("key-derive-signal-thrower");
        List<Call> first = assertDistinctAndRepeatable(job, 2);
        String p = "operaton-" + waiter + "-" + job.getId() + "-key-derive-signal-twins/send-";
        assertThat(keys(first)).containsExactlyInAnyOrder(p + "1", p + "2");
    }

    /** Two instances of one process, each with its own job: their keys never meet (the job id differs). */
    @Test
    void twoProcessInstancesDoNotShareKeys() {
        Job a = asyncJobOf("key-derive-loop");
        Job b = asyncJobOf("key-derive-loop");
        List<String> keysA = keys(assertDistinctAndRepeatable(a, 3));
        List<String> keysB = keys(assertDistinctAndRepeatable(b, 3));
        assertThat(keysA).doesNotContainAnyElementsOf(keysB);
    }

    // ---------------------------------------------------------------- characters, through the connector and WireMock

    /**
     * A key with a character outside US-ASCII goes out as the SHA-256 of its text, through the connector, and the
     * retry sends the key of the first run. 0.2.0 could not send a key with a character above U+00FF at all (the client
     * refused it before a request left) and sent a Latin-1 letter as {@code ?} (HTTP/1.1 header bytes are US-ASCII in
     * the client).
     */
    @ParameterizedTest(name = "{0}")
    @CsvSource({"key-nonascii-cyrillic,Создать_клиента,false", "key-nonascii-umlaut,Kunde_anlegen_für_Größe,true"})
    void theKeyOfANonAsciiActivityIdIsHashedAndRepeatedOnTheRetry(String process, String activity, boolean sentBy020) {
        var wiremock = StripeStubs.WIREMOCK;
        wiremock.resetAll();
        wiremock.stubFor(post("/v1/customers")
                .atPriority(1)
                .willReturn(aResponse().withStatus(401).withBody("{\"error\":{\"type\":\"authentication_error\"}}")));
        Job job = asyncJobOf(process);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("HTTP 401");
        List<String> first = customerKeys();
        wiremock.resetAll();
        wiremock.stubFor(post("/v1/customers").willReturn(aResponse().withBody("{\"id\":\"cus_1\"}")));
        engine.getManagementService().executeJob(job.getId());
        List<String> keys = customerKeys();
        assertThat(first).as("the retry sends the key of the first run").isEqualTo(keys);

        String v020 = v020Key(job.getProcessInstanceId(), job.getId(), activity, 1);
        assertThat(keys).containsExactly(sha256Key(v020));
        var v020Request = HttpRequest.newBuilder().uri(URI.create("http://localhost/"));
        if (sentBy020) {
            assertThatCode(() -> v020Request.header("Idempotency-Key", v020))
                    .as("0.2.0 sent this key, '?' for each Latin-1 letter")
                    .doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> v020Request.header("Idempotency-Key", v020))
                    .as("0.2.0 could not send this key")
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    /**
     * Two connector writes in one job whose activity ids differ only in one Latin-1 letter ({@code Zahlung_ä},
     * {@code Zahlung_ö}) send different keys, and the retry sends them again. 0.2.0 put {@code
     * operaton-<pi>-<job>-Zahlung_?-1} on the wire for both, so Stripe answered the second write from the first and
     * the second customer (or charge) was never created.
     */
    @Test
    void twoWritesWhoseIdsDifferOnlyInALatin1LetterSendDifferentKeys() {
        Job job = asyncJobOf("key-connector-umlaut-pair");
        List<String> keys = connectorRunAndRetry(job, 2);
        String a = v020Key(job.getProcessInstanceId(), job.getId(), "Zahlung_\u00e4", 1);
        String o = v020Key(job.getProcessInstanceId(), job.getId(), "Zahlung_\u00f6", 1);
        assertThat(onTheWire(a))
                .as("0.2.0 sent the same key for both")
                .isEqualTo(onTheWire(o))
                .endsWith("-Zahlung_?-1");
        assertThat(keys)
                .as("distinct keys, the hash of each key text")
                .containsExactlyInAnyOrder(sha256Key(a), sha256Key(o));
    }

    /**
     * Row 1 through the connector (the key is taken from the engine's current execution, not a delegate's): three
     * items of a parallel multi-instance connector write send 0.2.0's keys, distinct, and the retry sends them again.
     */
    @Test
    void aMultiInstanceConnectorWriteSendsTheKeysOfVersion020() {
        Job job = asyncJobOf("key-connector-mi");
        List<String> keys = connectorRunAndRetry(job, 3);
        String p = "operaton-" + job.getProcessInstanceId() + "-" + job.getId() + "-charge-";
        assertThat(keys).containsExactlyInAnyOrder(p + "1", p + "2", p + "3");
    }

    /**
     * Runs a job of connector writes to its planned failure (after the writes, when the command commits), then again
     * to the end, against WireMock answering every write; asserts (i) distinct keys in the first run and (ii) the same
     * keys in the retry, and returns them.
     */
    private static List<String> connectorRunAndRetry(Job job, int writes) {
        var wiremock = StripeStubs.WIREMOCK;
        wiremock.resetAll();
        wiremock.stubFor(post("/v1/customers").willReturn(aResponse().withBody("{\"id\":\"cus_1\"}")));
        KeyProbe.failRuns(true);
        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasStackTraceContaining("planned failure of the run");
        List<String> first = customerKeys();
        assertThat(first).as("writes of the failed run").hasSize(writes);
        assertThat(new HashSet<>(first)).as("(i) pairwise distinct: %s", first).hasSameSizeAs(first);
        wiremock.resetRequests();
        KeyProbe.failRuns(false);
        engine.getManagementService().executeJob(job.getId());
        assertThat(customerKeys()).as("(ii) the retry sends the same keys").isEqualTo(first);
        return first;
    }

    private static List<String> customerKeys() {
        return StripeStubs.WIREMOCK.findAll(postRequestedFor(urlEqualTo("/v1/customers"))).stream()
                .map(r -> r.getHeader("Idempotency-Key"))
                .toList();
    }
}
