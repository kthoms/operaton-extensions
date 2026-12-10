/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.kthoms.operaton.connector.awslambda.LambdaConfig;
import io.github.kthoms.operaton.connector.awslambda.LambdaConnectorException;
import io.github.kthoms.operaton.connector.awslambda.LambdaPayloadTooLargeException;
import io.github.kthoms.operaton.connector.awslambda.LambdaRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/**
 * The invocation against a server that speaks the Lambda Invoke protocol (HTTP, the real wire format
 * the SDK sends and parses), so the answers LocalStack cannot be made to give are reproduced exactly:
 * throttling, a function error whose body is no JSON, a slow server, an answer in multibyte text.
 * Real layers: the AWS SDK client, the HTTP transport, the connector. Stubbed: the Lambda service.
 */
class LambdaInvokeProtocolTest {

    /** What the stub saw of one request. */
    record Seen(String path, String query, Map<String, String> headers, byte[] body) {}

    /** What the stub answers. */
    record Answer(int status, Map<String, String> headers, byte[] body, long delayMillis) {
        static Answer ok(String body) {
            return new Answer(200, Map.of(), body.getBytes(StandardCharsets.UTF_8), 0);
        }

        static Answer functionError(String kind, String body) {
            return new Answer(200, Map.of("X-Amz-Function-Error", kind), body.getBytes(StandardCharsets.UTF_8), 0);
        }

        static Answer service(int status, String errorType, String message) {
            return new Answer(
                    status,
                    Map.of("x-amzn-ErrorType", errorType),
                    ("{\"Type\":\"User\",\"Message\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8),
                    0);
        }
    }

    private HttpServer server;
    private ExecutorService serverThreads;
    private final List<Seen> seen = new CopyOnWriteArrayList<>();
    private volatile java.util.function.Function<Seen, Answer> behaviour = request -> Answer.ok("{}");
    private LambdaRegistry registry;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverThreads = Executors.newFixedThreadPool(32);
        server.setExecutor(serverThreads);
        server.createContext("/", this::handle);
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (registry != null) {
            registry.close();
        }
        server.stop(0);
        serverThreads.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        Map<String, String> headers = new HashMap<>();
        exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
        Seen request = new Seen(
                exchange.getRequestURI().getPath(),
                exchange.getRequestURI().getQuery(),
                headers,
                exchange.getRequestBody().readAllBytes());
        seen.add(request);
        Answer answer = behaviour.apply(request);
        try {
            if (answer.delayMillis() > 0) {
                Thread.sleep(answer.delayMillis());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        answer.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
        exchange.getResponseHeaders().add("x-amzn-RequestId", "req-" + seen.size());
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        if (answer.body().length == 0) {
            exchange.sendResponseHeaders(answer.status(), -1);
        } else {
            exchange.sendResponseHeaders(answer.status(), answer.body().length);
            exchange.getResponseBody().write(answer.body());
        }
        exchange.close();
    }

    private void connect(Consumer<LambdaConfig> customize, int stringLimit) {
        LambdaConfig config = new LambdaConfig();
        config.setEndpoint("http://127.0.0.1:" + server.getAddress().getPort());
        config.setAccessKey("a");
        config.setSecretKey("b");
        customize.accept(config);
        registry = new LambdaRegistry(Map.of("stub", config), null, stringLimit);
    }

    private void connect() {
        connect(c -> {}, 2000);
    }

    private Map<String, Object> invoke(Object... parameters) {
        Map<String, Object> map = new HashMap<>();
        map.put("functionName", "fn");
        for (int i = 0; i < parameters.length; i += 2) {
            map.put((String) parameters[i], parameters[i + 1]);
        }
        return LambdaInvokeAction.execute(registry, map);
    }

    // ---- throttling, service errors, retries

    @Test
    void throttlingFailsTheCallAfterExactlyOneRequestByDefault() {
        connect();
        behaviour = r -> Answer.service(429, "TooManyRequestsException", "Rate Exceeded.");

        assertThatThrownBy(() -> invoke())
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("Cannot invoke function 'fn' on Lambda connection 'stub'")
                .hasMessageContaining("TooManyRequestsException")
                .hasMessageContaining("HTTP 429");
        assertThat(seen).as("no hidden SDK retry runs the function twice").hasSize(1);
    }

    @Test
    void throttlingIsRetriedUpToMaxAttemptsWhenConfigured() {
        connect(c -> c.setMaxAttempts(3), 2000);
        behaviour = r -> Answer.service(429, "TooManyRequestsException", "Rate Exceeded.");

        assertThatThrownBy(() -> invoke()).hasMessageContaining("TooManyRequestsException");
        assertThat(seen).hasSize(3);
    }

    @Test
    void throttlingThatClearsOnTheSecondAttemptSucceedsWhenRetriesAreAllowed() {
        connect(c -> c.setMaxAttempts(2), 2000);
        AtomicInteger calls = new AtomicInteger();
        behaviour = r -> calls.incrementAndGet() == 1
                ? Answer.service(429, "TooManyRequestsException", "Rate Exceeded.")
                : Answer.ok("{\"ok\":true}");

        assertThat(invoke()).containsEntry("payload", "{\"ok\":true}").containsEntry("statusCode", 200);
        assertThat(seen).hasSize(2);
    }

    @Test
    void serviceExceptionIsNotRetriedByDefaultAndKeepsTheStatus() {
        connect();
        behaviour = r -> Answer.service(500, "ServiceException", "internal");

        assertThatThrownBy(() -> invoke()).hasMessageContaining("HTTP 500");
        assertThat(seen).hasSize(1);
    }

    @Test
    void requestTooLargeAnsweredByLambdaIsAConnectorFailureNotAFunctionError() {
        connect();
        behaviour = r -> Answer.service(413, "RequestTooLargeException", "Request must be smaller than 6291456 bytes");

        assertThatThrownBy(() -> invoke())
                .isInstanceOf(LambdaConnectorException.class)
                .isNotInstanceOf(LambdaPayloadTooLargeException.class)
                .hasMessageContaining("RequestTooLargeException")
                .hasMessageContaining("HTTP 413");
    }

    @Test
    void serviceErrorMessageIsCutToTheStringVariableLimit() {
        connect(c -> {}, 60);
        behaviour = r -> Answer.service(500, "ServiceException", "x".repeat(500));

        assertThatThrownBy(() -> invoke())
                .isInstanceOfSatisfying(
                        LambdaConnectorException.class,
                        e -> assertThat(e.getMessage()).hasSize(60).endsWith("..."));
    }

    // ---- timeout

    @Test
    void aServerThatAnswersAfterTheSocketTimeoutFailsTheCallOnceWithoutRetry() {
        connect(c -> c.setSocketTimeout(Duration.ofMillis(300)), 2000);
        behaviour = r -> new Answer(200, Map.of(), "{}".getBytes(StandardCharsets.UTF_8), 2000);

        assertThatThrownBy(() -> invoke())
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("Cannot invoke function 'fn' on Lambda connection 'stub'")
                .hasCauseInstanceOf(software.amazon.awssdk.core.exception.SdkClientException.class);
        assertThat(seen).hasSize(1);
    }

    // ---- function errors: the shapes of the error document

    @Test
    void errorDocumentWithAnErrorTypeBecomesABpmnErrorWithThatCode() {
        connect();
        behaviour = r -> Answer.functionError(
                "Handled", "{\"errorType\":\"CreditRejected\",\"errorMessage\":\"limit 1000 exceeded\"}");

        assertThatThrownBy(() -> invoke()).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo("CreditRejected");
            assertThat(e.getMessage()).contains("Function 'fn' failed (Handled): limit 1000 exceeded");
        });
    }

    @Test
    void errorBodyThatIsNoJsonGetsTheDefaultCodeAndTheRawTextAsMessage() {
        connect();
        behaviour = r -> Answer.functionError("Unhandled", "RequestId: 1 Error: Task timed out after 3.00 seconds");

        assertThatThrownBy(() -> invoke("onFunctionError", "bpmnError")).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(LambdaInvokeAction.DEFAULT_ERROR_CODE);
            assertThat(e.getMessage())
                    .isEqualTo("Function 'fn' failed (Unhandled): RequestId: 1 Error: Task timed out after 3.00"
                            + " seconds");
        });
    }

    @Test
    void errorDocumentWithoutAnErrorTypeGetsTheDefaultCode() {
        connect();
        behaviour = r -> Answer.functionError("Unhandled", "{\"errorMessage\":\"no type\"}");

        assertThatThrownBy(() -> invoke("onFunctionError", "bpmnError"))
                .isInstanceOfSatisfying(
                        BpmnError.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(LambdaInvokeAction.DEFAULT_ERROR_CODE));
    }

    @Test
    void errorDocumentWithABlankOrNonTextErrorTypeGetsTheDefaultCode() {
        connect();
        for (String document : List.of("{\"errorType\":\"  \"}", "{\"errorType\":7,\"errorMessage\":\"m\"}")) {
            behaviour = r -> Answer.functionError("Unhandled", document);

            assertThatThrownBy(() -> invoke("onFunctionError", "bpmnError"))
                    .as(document)
                    .isInstanceOfSatisfying(
                            BpmnError.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(LambdaInvokeAction.DEFAULT_ERROR_CODE));
        }
    }

    @Test
    void functionErrorWithAnEmptyBodyHasNoDetails() {
        connect();
        behaviour = r -> Answer.functionError("Unhandled", "");

        assertThatThrownBy(() -> invoke("onFunctionError", "bpmnError")).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo(LambdaInvokeAction.DEFAULT_ERROR_CODE);
            assertThat(e.getMessage()).isEqualTo("Function 'fn' failed (Unhandled): no details");
        });
    }

    @Test
    void malformedErrorBodyInResultModeIsReturnedRawWithoutErrorFields() {
        connect();
        behaviour = r -> Answer.functionError("Unhandled", "{\"errorType\": ");

        Map<String, Object> result = invoke("onFunctionError", "result");

        assertThat(result)
                .containsEntry("functionError", "Unhandled")
                .containsEntry("errorType", null)
                .containsEntry("errorMessage", null)
                .containsEntry("payload", "{\"errorType\": ");
    }

    @Test
    void functionErrorMessageIsCutToTheStringVariableLimitInEveryMode() {
        connect(c -> {}, 80);
        String document = "{\"errorType\":\"E\",\"errorMessage\":\"" + "m".repeat(400) + "\"}";
        behaviour = r -> Answer.functionError("Unhandled", document);

        assertThatThrownBy(() -> invoke("onFunctionError", "bpmnError"))
                .isInstanceOfSatisfying(
                        BpmnError.class,
                        e -> assertThat(e.getMessage()).hasSize(80).endsWith("..."));
        assertThatThrownBy(() -> invoke("onFunctionError", "fail"))
                .isInstanceOfSatisfying(
                        LambdaConnectorException.class,
                        e -> assertThat(e.getMessage()).hasSize(80).endsWith("..."));
        Map<String, Object> result = invoke("onFunctionError", "result");
        assertThat((String) result.get("errorMessage")).hasSize(80).endsWith("...");
        assertThat(result.get("payloadOverflow")).isEqualTo(true);
        assertThat(result.get("payload")).isNull();
        assertThat((byte[]) result.get("payloadBytes")).hasSize(document.length());
    }

    // ---- multibyte text: limits count bytes (request) and characters (string variables)

    @Test
    void requestLimitCountsBytesNotCharacters() {
        connect(c -> c.setMaxSyncPayloadBytes(10), 2000);
        // three euro signs are 3 characters and 9 bytes, with one ASCII byte exactly the limit
        invoke("payload", "€€€");
        invoke("payload", "€€€a");
        assertThat(seen).hasSize(2);
        assertThat(seen.get(1).body()).hasSize(10);

        // four euro signs are 4 characters (below the limit) but 12 bytes
        assertThatThrownBy(() -> invoke("payload", "€€€€"))
                .isInstanceOfSatisfying(LambdaPayloadTooLargeException.class, e -> {
                    assertThat(e.getSize()).isEqualTo(12);
                    assertThat(e.getLimit()).isEqualTo(10);
                });
        assertThat(seen).as("nothing was sent for the refused payload").hasSize(2);
    }

    @Test
    void asynchronousLimitCountsBytesAndSurrogatePairs() {
        connect(c -> c.setMaxAsyncPayloadBytes(8), 2000);
        behaviour = r -> new Answer(202, Map.of(), new byte[0], 0);
        // an emoji is 2 chars and 4 bytes: two of them are exactly 8 bytes, a third char byte is 9
        invoke("payload", "😀😀", "invocationType", "Event");
        assertThatThrownBy(() -> invoke("payload", "😀😀a", "invocationType", "Event"))
                .isInstanceOf(LambdaPayloadTooLargeException.class)
                .hasMessageContaining("the 9 byte payload exceeds the 8 byte limit of an Event invocation");
        assertThat(seen).hasSize(1);
    }

    @Test
    void multibyteTextArrivesAtTheFunctionIntact() {
        connect();
        invoke("payload", Map.of("name", "Jürgen € 😀"));

        assertThat(new String(seen.get(0).body(), StandardCharsets.UTF_8)).isEqualTo("{\"name\":\"Jürgen € 😀\"}");
    }

    @Test
    void stringVariableLimitCountsCharactersWhilePayloadLengthCountsBytes() {
        connect();
        // 2000 euro signs: 2000 characters (fits) but 6000 bytes (more than 4000, the widest column)
        String atLimit = "€".repeat(2000);
        behaviour = r -> Answer.ok(atLimit);
        Map<String, Object> fits = invoke();
        assertThat(fits).containsEntry("payload", atLimit).containsEntry("payloadOverflow", false);
        assertThat(fits).containsEntry("payloadLength", 6000);

        String overLimit = "€".repeat(2001);
        behaviour = r -> Answer.ok(overLimit);
        Map<String, Object> overflows = invoke();
        assertThat(overflows).containsEntry("payload", null).containsEntry("payloadOverflow", true);
        assertThat(overflows).containsEntry("payloadLength", 6003);
        assertThat((byte[]) overflows.get("payloadBytes")).isEqualTo(overLimit.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void responseOfExactlyTheLimitDoesNotOverflowAndOneMoreDoes() {
        connect(c -> {}, 100);
        behaviour = r -> Answer.ok("a".repeat(100));
        assertThat(invoke()).containsEntry("payloadOverflow", false);
        behaviour = r -> Answer.ok("a".repeat(101));
        assertThat(invoke()).containsEntry("payloadOverflow", true).containsEntry("payload", null);
    }

    // ---- asynchronous invocation, options on the wire

    @Test
    void eventInvocationSendsTheTypeHeaderAndReturnsTheEmptyAcceptance() {
        connect();
        behaviour = r -> new Answer(202, Map.of(), new byte[0], 0);

        Map<String, Object> result = invoke("invocationType", "async", "payload", "{\"a\":1}");

        assertThat(seen.get(0).headers()).containsEntry("x-amz-invocation-type", "Event");
        assertThat(seen.get(0).path()).isEqualTo("/2015-03-31/functions/fn/invocations");
        assertThat(result)
                .containsEntry("statusCode", 202)
                .containsEntry("payload", null)
                .containsEntry("payloadLength", 0)
                .containsEntry("payloadOverflow", false)
                .containsEntry("invocationType", "Event");
        assertThat((byte[]) result.get("payloadBytes")).isEmpty();
    }

    @Test
    void synchronousInvocationSendsQualifierClientContextAndLogRequest() {
        connect();
        behaviour = r -> new Answer(
                200,
                Map.of(
                        "X-Amz-Log-Result",
                        Base64.getEncoder().encodeToString("START\nEND\n".getBytes(StandardCharsets.UTF_8)),
                        "X-Amz-Executed-Version",
                        "7"),
                "{}".getBytes(StandardCharsets.UTF_8),
                0);

        Map<String, Object> result =
                invoke("qualifier", "live", "clientContext", "{\"k\":\"v\"}", "logTail", true, "payload", "{}");

        Seen request = seen.get(0);
        assertThat(request.query()).isEqualTo("Qualifier=live");
        assertThat(request.headers()).containsEntry("x-amz-invocation-type", "RequestResponse");
        assertThat(request.headers()).containsEntry("x-amz-log-type", "Tail");
        assertThat(new String(
                        Base64.getDecoder().decode(request.headers().get("x-amz-client-context")),
                        StandardCharsets.UTF_8))
                .isEqualTo("{\"k\":\"v\"}");
        assertThat(result).containsEntry("logTail", "START\nEND\n").containsEntry("executedVersion", "7");
    }

    @Test
    void logTailLongerThanTheLimitIsCut() {
        connect(c -> {}, 40);
        behaviour = r -> new Answer(
                200,
                Map.of(
                        "X-Amz-Log-Result",
                        Base64.getEncoder().encodeToString("l".repeat(500).getBytes(StandardCharsets.UTF_8))),
                "{}".getBytes(StandardCharsets.UTF_8),
                0);

        assertThat((String) invoke("logTail", true).get("logTail")).hasSize(40).startsWith("...");
    }

    @Test
    void noPayloadSendsAnEmptyBody() {
        connect();
        invoke();

        assertThat(seen.get(0).body()).isEmpty();
    }

    @Test
    void emptyResponseOfASynchronousCallHasNoPayloadText() {
        connect();
        behaviour = r -> new Answer(200, Map.of(), new byte[0], 0);

        assertThat(invoke()).containsEntry("payload", null).containsEntry("payloadLength", 0);
    }

    // ---- default mapping: Handled is a BPMN error, anything else fails the job

    @Test
    void anUnhandledFunctionErrorFailsTheJobByDefaultAndIsNotABpmnError() {
        connect();
        behaviour =
                r -> Answer.functionError("Unhandled", "{\"errorType\":\"Sandbox.Timedout\",\"errorMessage\":\"t\"}");

        assertThatThrownBy(() -> invoke())
                .isInstanceOf(LambdaConnectorException.class)
                .isNotInstanceOf(BpmnError.class)
                .hasMessage("Function 'fn' failed (Unhandled): t");
        assertThatThrownBy(() -> invoke("onFunctionError", "default")).isInstanceOf(LambdaConnectorException.class);
    }

    @Test
    void aFunctionErrorWithAnUnknownKindFailsTheJobByDefault() {
        connect();
        behaviour = r -> Answer.functionError("Mystery", "{\"errorType\":\"X\"}");

        assertThatThrownBy(() -> invoke())
                .isInstanceOf(LambdaConnectorException.class)
                .isNotInstanceOf(BpmnError.class);
    }

    @Test
    void aHandledFunctionErrorIsABpmnErrorByDefaultAndFailsTheJobInFailMode() {
        connect();
        behaviour = r -> Answer.functionError("Handled", "{\"errorType\":\"CreditRejected\",\"errorMessage\":\"m\"}");

        assertThatThrownBy(() -> invoke()).isInstanceOf(BpmnError.class);
        assertThatThrownBy(() -> invoke("onFunctionError", "bpmnError")).isInstanceOf(BpmnError.class);
        assertThatThrownBy(() -> invoke("onFunctionError", "fail"))
                .isInstanceOf(LambdaConnectorException.class)
                .isNotInstanceOf(BpmnError.class);
        assertThat(invoke("onFunctionError", "result")).containsEntry("errorType", "CreditRejected");
    }

    @Test
    void anUnhandledErrorIsABpmnErrorOnlyWhenAskedFor() {
        connect();
        behaviour = r -> Answer.functionError("Unhandled", "{\"errorType\":\"ValueError\",\"errorMessage\":\"m\"}");

        assertThatThrownBy(() -> invoke("onFunctionError", "bpmnError"))
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo("ValueError"));
    }

    @Test
    void anErrorTypeLongerThanTheStringVariableLimitIsNotUsedAsTheErrorCode() {
        connect(c -> {}, 50);
        String longType = "T".repeat(51);
        behaviour = r -> Answer.functionError("Handled", "{\"errorType\":\"" + longType + "\",\"errorMessage\":\"m\"}");

        assertThatThrownBy(() -> invoke()).isInstanceOfSatisfying(BpmnError.class, e -> {
            assertThat(e.getErrorCode())
                    .isEqualTo(LambdaInvokeAction.DEFAULT_ERROR_CODE)
                    .hasSizeLessThanOrEqualTo(50);
            assertThat(e.getMessage()).hasSizeLessThanOrEqualTo(50);
        });
        String atLimit = "T".repeat(50);
        behaviour = r -> Answer.functionError("Handled", "{\"errorType\":\"" + atLimit + "\"}");
        assertThatThrownBy(() -> invoke())
                .isInstanceOfSatisfying(
                        BpmnError.class, e -> assertThat(e.getErrorCode()).isEqualTo(atLimit));
    }

    // ---- allowed-functions

    @Test
    void functionsOutsideAllowedFunctionsAreRefusedBeforeTheCall() {
        connect(
                c -> c.setAllowedFunctions(List.of(
                        "fn", "123456789012:function:partial", "arn:aws:lambda:eu-west-1:123456789012:function:full")),
                2000);

        invoke("functionName", "fn");
        invoke("functionName", "fn:live");
        invoke("functionName", "123456789012:function:partial:7");
        invoke("functionName", "arn:aws:lambda:eu-west-1:123456789012:function:full");
        invoke("functionName", "arn:aws:lambda:eu-west-1:123456789012:function:full:prod");
        assertThat(seen).hasSize(5);

        for (String other : List.of(
                "other",
                "fn2",
                "arn:aws:lambda:eu-west-1:999999999999:function:full",
                "arn:aws:lambda:eu-west-1:123456789012:function:fn",
                "full")) {
            assertThatThrownBy(() -> invoke("functionName", other))
                    .as(other)
                    .isInstanceOf(LambdaConnectorException.class)
                    .hasMessageContaining("not in allowed-functions");
        }
        assertThat(seen).as("nothing was sent for a refused function").hasSize(5);
    }

    @Test
    void anEmptyAllowListAllowsEveryFunction() {
        connect();

        invoke("functionName", "anything");

        assertThat(seen).hasSize(1);
    }

    @Test
    void aBlankAllowedFunctionsEntryStopsTheStartup() {
        assertThatThrownBy(() -> connect(c -> c.setAllowedFunctions(List.of("fn", " ")), 2000))
                .hasMessageContaining("allowed-functions must not contain a blank entry");
    }

    // ---- payload conversion: unsupported values fail loudly instead of becoming toString()

    @Test
    void nestedArraysAreWrittenAsJsonArrays() {
        connect();
        invoke("payload", Map.of("a", new Object[] {1, "x", new int[] {2, 3}}, "e", Thread.State.NEW));

        String body = new String(seen.get(0).body(), StandardCharsets.UTF_8);
        assertThat(body).contains("\"a\":[1,\"x\",[2,3]]").contains("\"e\":\"NEW\"");
    }

    @Test
    void unsupportedNestedValuesAreRefusedNamingTheirPathAndNothingIsSent() {
        connect();
        Map<String, Object> inner = new java.util.LinkedHashMap<>();
        inner.put("when", new java.util.Date());
        for (Object bad : List.of(
                new java.util.Date(),
                java.time.Instant.now(),
                new byte[] {1},
                new Object(),
                Double.NaN,
                Float.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY,
                new java.util.concurrent.atomic.DoubleAdder())) {
            assertThatThrownBy(() -> invoke("payload", Map.of("items", List.of(1, bad))))
                    .as(String.valueOf(bad.getClass()))
                    .isInstanceOf(LambdaConnectorException.class)
                    .hasMessageContaining("$.items[1]");
        }
        assertThatThrownBy(() -> invoke("payload", Map.of("outer", inner)))
                .hasMessageContaining("java.util.Date at $.outer.when");
        assertThatThrownBy(() -> invoke("payload", Map.of(new Object(), 1))).hasMessageContaining("(map key)");
        assertThat(seen).isEmpty();
    }

    @Test
    void aCyclicPayloadIsRefusedInsteadOfOverflowingTheStack() {
        connect();
        List<Object> cycle = new ArrayList<>();
        cycle.add(cycle);

        assertThatThrownBy(() -> invoke("payload", cycle))
                .hasMessageContaining("reference cycle")
                .hasMessageContaining("java.util.ArrayList at $[0]");
        assertThat(seen).isEmpty();
    }

    @Test
    void numbersOfTheJdkTypesAreWrittenExactly() {
        connect();
        invoke(
                "payload",
                List.of(
                        1,
                        2L,
                        (short) 3,
                        (byte) 4,
                        1.5d,
                        2.5f,
                        new java.math.BigDecimal("1.10"),
                        java.math.BigInteger.TEN,
                        new AtomicInteger(5),
                        true));

        assertThat(new String(seen.get(0).body(), StandardCharsets.UTF_8))
                .isEqualTo("[1,2,3,4,1.5,2.5,1.10,10,5,true]");
    }

    // ---- other wire behaviour

    @Test
    void anEventInvocationThatIsNotAcknowledgedWith202IsAFailure() {
        connect();
        behaviour = r -> Answer.ok("{}");

        assertThatThrownBy(() -> invoke("invocationType", "Event"))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("an Event invocation answered HTTP 200 instead of 202");
    }

    @Test
    void aClientContextAboveLambdasLimitIsRefusedBeforeTheCall() {
        connect();
        String atLimit = "x".repeat(3583);

        invoke("clientContext", atLimit);
        assertThatThrownBy(() -> invoke("clientContext", atLimit + "x"))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("the clientContext is 3584 bytes, Lambda accepts at most 3583");
        assertThat(seen).hasSize(1);
    }

    @Test
    void theLogTailKeepsItsEndWhenCut() {
        connect(c -> {}, 30);
        String log = "FIRST-LINE\n" + "m".repeat(200) + "\nREPORT RequestId: 1 Duration: 5 ms";
        behaviour = r -> new Answer(
                200,
                Map.of("X-Amz-Log-Result", Base64.getEncoder().encodeToString(log.getBytes(StandardCharsets.UTF_8))),
                "{}".getBytes(StandardCharsets.UTF_8),
                0);

        String tail = (String) invoke("logTail", true).get("logTail");

        assertThat(tail)
                .hasSize(30)
                .startsWith("...")
                .endsWith("Duration: 5 ms")
                .doesNotContain("FIRST-LINE");
    }

    @Test
    void aMalformedLogHeaderIsAConnectorFailure() {
        connect();
        behaviour = r -> new Answer(
                200, Map.of("X-Amz-Log-Result", "***not base64***"), "{}".getBytes(StandardCharsets.UTF_8), 0);

        assertThatThrownBy(() -> invoke("logTail", true))
                .isInstanceOf(LambdaConnectorException.class)
                .hasMessageContaining("not valid Base64");
    }

    @Test
    void cuttingNeverSplitsASurrogatePair() {
        assertThat(Text.cut("abc😀def", 7)).isEqualTo("abc...");
        assertThat(Text.cutKeepingEnd("abc😀def", 7)).isEqualTo("...def");
        assertThat(Text.cutKeepingEnd("abcdefgh", 6)).isEqualTo("...fgh");
        assertThat(Text.cutKeepingEnd("abc", 6)).isEqualTo("abc");
    }

    // ---- credentials never leak: a distinctive secret must be absent from every output

    private static final String ACCESS_KEY = "AKIATESTACCESS7777";
    private static final String SECRET_KEY = "s3cr3t-Distinctive-KEY-9f8e7d6c";
    private static final String SESSION_TOKEN = "t0k3n-Distinctive-SESSION-1a2b3c4d";

    private ch.qos.logback.classic.Logger rootLogger;
    private ch.qos.logback.classic.Level rootLevel;
    private ch.qos.logback.classic.Logger connectorLogger;
    private ch.qos.logback.classic.Level connectorLevel;
    private ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> logged;

    private void captureAllLogs() {
        rootLogger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        rootLevel = rootLogger.getLevel();
        logged = new ch.qos.logback.core.read.ListAppender<>();
        logged.start();
        rootLogger.addAppender(logged);
        rootLogger.setLevel(ch.qos.logback.classic.Level.TRACE);
        // logback-test.xml pins the connector's loggers at WARN: lift them to TRACE for this test
        connectorLogger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger("io.github.kthoms.operaton");
        connectorLevel = connectorLogger.getLevel();
        connectorLogger.setLevel(ch.qos.logback.classic.Level.TRACE);
    }

    private void stopCapturingLogs() {
        rootLogger.detachAppender(logged);
        rootLogger.setLevel(rootLevel);
        connectorLogger.setLevel(connectorLevel);
    }

    /**
     * The connector's own log output (every level) holds none of the credentials. The AWS SDK's own
     * DEBUG logging of the signing step (logger {@code ...DefaultV4RequestSigner}) does write the
     * canonical request, with the session token and the access key id, which is why the README says
     * not to enable DEBUG for {@code software.amazon.awssdk}; even there the secret key never appears.
     */
    private void assertNoCredentialsLogged() {
        StringBuilder connector = new StringBuilder();
        StringBuilder all = new StringBuilder();
        for (ch.qos.logback.classic.spi.ILoggingEvent event : logged.list) {
            String text = event.getFormattedMessage()
                    + (event.getThrowableProxy() == null
                            ? ""
                            : event.getThrowableProxy().getMessage());
            all.append(text).append('\n');
            if (event.getLoggerName().startsWith("io.github.kthoms")) {
                connector.append(text).append('\n');
            }
        }
        assertThat(connector.toString())
                .doesNotContain(SECRET_KEY)
                .doesNotContain(SESSION_TOKEN)
                .doesNotContain(ACCESS_KEY);
        assertThat(all.toString())
                .as("the secret key is never logged, not even by the SDK")
                .doesNotContain(SECRET_KEY);
    }

    private static String everythingOf(Throwable e) {
        StringBuilder all = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            all.append(t).append('\n');
            for (StackTraceElement frame : t.getStackTrace()) {
                all.append(frame).append('\n');
            }
        }
        return all.toString();
    }

    @Test
    void staticCredentialsAppearNowhereInResultsMessagesExceptionsOrLogs() {
        captureAllLogs();
        try {
            connect(
                    c -> {
                        c.setAccessKey(ACCESS_KEY);
                        c.setSecretKey(SECRET_KEY);
                        c.setSessionToken(SESSION_TOKEN);
                        c.setMaxAttempts(2);
                    },
                    2000);
            StringBuilder everything = new StringBuilder();

            everything.append(invoke("payload", "{}"));
            behaviour = r -> Answer.service(500, "ServiceException", "internal");
            everything.append(thrownBy(() -> invoke()));
            behaviour = r -> Answer.service(429, "TooManyRequestsException", "Rate Exceeded.");
            everything.append(thrownBy(() -> invoke()));
            behaviour = r -> Answer.functionError("Unhandled", "{\"errorType\":\"E\",\"errorMessage\":\"m\"}");
            everything.append(thrownBy(() -> invoke()));
            everything.append(thrownBy(() -> invoke("onFunctionError", "bpmnError")));
            everything.append(registry.connection(null).config());
            assertThat(logged.list)
                    .as("the capture is live: the SDK logs at TRACE")
                    .isNotEmpty();
            assertThat(logged.list)
                    .as("the connector's own DEBUG output is captured, so 'every level' is covered")
                    .anySatisfy(event -> {
                        assertThat(event.getLoggerName()).startsWith("io.github.kthoms.operaton");
                        assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.DEBUG);
                    });
            assertThat(everything.toString())
                    .doesNotContain(SECRET_KEY)
                    .doesNotContain(SESSION_TOKEN)
                    .doesNotContain(ACCESS_KEY);
            assertNoCredentialsLogged();
            // the request itself is signed with them, so the stub did receive the access key id
            assertThat(seen.get(0).headers().get("authorization"))
                    .contains(ACCESS_KEY)
                    .doesNotContain(SECRET_KEY);
        } finally {
            stopCapturingLogs();
        }
    }

    @Test
    void aTransportFailureDoesNotLeakCredentials() {
        captureAllLogs();
        try {
            LambdaConfig config = new LambdaConfig();
            config.setEndpoint("http://127.0.0.1:1");
            config.setAccessKey(ACCESS_KEY);
            config.setSecretKey(SECRET_KEY);
            config.setSessionToken(SESSION_TOKEN);
            registry = new LambdaRegistry(Map.of("down", config), null);

            Throwable thrown = caught(() -> invoke());

            assertThat(thrown).isInstanceOf(LambdaConnectorException.class);
            assertThat(everythingOf(thrown))
                    .doesNotContain(SECRET_KEY)
                    .doesNotContain(SESSION_TOKEN)
                    .doesNotContain(ACCESS_KEY);
            assertNoCredentialsLogged();
        } finally {
            stopCapturingLogs();
        }
    }

    @Test
    void theConfigurationNeverPrintsItsCredentials() {
        LambdaConfig config = new LambdaConfig();
        config.setAccessKey(ACCESS_KEY);
        config.setSecretKey(SECRET_KEY);
        config.setSessionToken(SESSION_TOKEN);

        assertThat(config.toString())
                .doesNotContain(ACCESS_KEY)
                .doesNotContain(SECRET_KEY)
                .doesNotContain(SESSION_TOKEN)
                .contains("credentials=static");
    }

    private static Throwable caught(Runnable call) {
        try {
            call.run();
        } catch (RuntimeException e) {
            return e;
        }
        throw new AssertionError("The call was expected to fail");
    }

    private static String thrownBy(Runnable call) {
        return everythingOf(caught(call));
    }

    // ---- concurrency

    @Test
    void concurrentInvocationsShareOneConnectionAndEachGetsItsOwnAnswer() throws Exception {
        connect();
        behaviour = r -> Answer.ok(new String(r.body(), StandardCharsets.UTF_8));
        int calls = 48;
        ExecutorService callers = Executors.newFixedThreadPool(16);
        try {
            List<Callable<Map<String, Object>>> tasks = new ArrayList<>();
            for (int i = 0; i < calls; i++) {
                String body = "{\"n\":" + i + "}";
                tasks.add(() -> invoke("payload", body));
            }
            List<Future<Map<String, Object>>> futures = callers.invokeAll(tasks);
            for (int i = 0; i < calls; i++) {
                assertThat(futures.get(i).get().get("payload")).isEqualTo("{\"n\":" + i + "}");
            }
        } finally {
            callers.shutdownNow();
        }
        assertThat(seen).hasSize(calls);
    }

    @Test
    void closedRegistryRefusesFurtherCalls() {
        connect();
        invoke();
        registry.close();

        assertThatThrownBy(() -> invoke()).isInstanceOf(LambdaConnectorException.class);
    }
}
