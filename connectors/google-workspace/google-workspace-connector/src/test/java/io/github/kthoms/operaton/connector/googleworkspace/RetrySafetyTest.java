/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.googleworkspace;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Class-level proof of the documented retry rule over all nine operations: HTTP 5xx is retried for
 * the idempotent operations only (a retried append, upload, share or send could duplicate the
 * effect), unless {@code retry-unsafe-operations} is set; a rate limit is retried for every
 * operation. A fresh operation that is added without a decision shows up as a failing row.
 */
class RetrySafetyTest {

    private static final int MAX_RETRIES = 2;

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    @BeforeEach
    void setUp() {
        wm.resetAll();
        Fixture.stubToken(wm);
    }

    private static Arguments op(boolean idempotent, Object... params) {
        return Arguments.of(params[1], idempotent, Fixture.params(params));
    }

    static Stream<Arguments> operations() {
        return Stream.of(
                op(true, "operation", "sheets.read", "spreadsheetId", "S1", "range", "A1"),
                op(true, "operation", "sheets.update", "spreadsheetId", "S1", "range", "A1", "values", "[[1]]"),
                op(false, "operation", "sheets.append", "spreadsheetId", "S1", "range", "A1", "values", "[[\"a\"]]"),
                op(false, "operation", "drive.upload", "name", "n.txt", "content", "x"),
                op(true, "operation", "drive.download", "fileId", "F1"),
                op(true, "operation", "drive.list", "folderId", "F1"),
                op(false, "operation", "drive.create-folder", "name", "n"),
                op(false, "operation", "drive.share", "fileId", "F1", "emailAddress", "a@example.com"),
                op(false, "operation", "gmail.send", "to", "a@example.com", "subject", "s", "body", "b"));
    }

    static Stream<Arguments> serverErrorsPerOperation() {
        return operations()
                .flatMap(a -> Stream.of(500, 502, 503, 504)
                        .map(status -> Arguments.of(a.get()[0], a.get()[1], a.get()[2], status)));
    }

    private static GoogleWorkspaceClient client(boolean retryUnsafe) {
        GoogleAccountConfig config = Fixture.account(wm.baseUrl());
        config.setMaxRetries(MAX_RETRIES);
        config.setRetryUnsafeOperations(retryUnsafe);
        return Fixture.client(config, new Fixture.RecordingSleeper(), new Fixture.MovableClock());
    }

    /** The requests to the Google APIs, the token endpoint excluded. */
    private static long apiRequests() {
        return wm.findAll(anyRequestedFor(anyUrl())).stream()
                .filter(r -> !r.getUrl().equals("/token"))
                .count();
    }

    private static void alwaysAnswer(int status) {
        wm.stubFor(any(anyUrl())
                .atPriority(10)
                .willReturn(aResponse()
                        .withStatus(status)
                        .withBody("{\"error\":{\"code\":" + status + ",\"status\":\"UNAVAILABLE\"}}")));
    }

    @ParameterizedTest(name = "{0} on HTTP {3}")
    @MethodSource("serverErrorsPerOperation")
    void aServerErrorIsRetriedOnlyForIdempotentOperations(
            String operation, boolean idempotent, Map<String, Object> params, int status) {
        alwaysAnswer(status);

        assertThatThrownBy(() -> client(false).execute(params, true))
                .isInstanceOfSatisfying(
                        GoogleApiException.class, e -> assertThat(e.getStatus()).isEqualTo(status));

        assertThat(apiRequests())
                .as("API requests of %s (idempotent=%s)", operation, idempotent)
                .isEqualTo(idempotent ? 1 + MAX_RETRIES : 1);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void retryUnsafeOperationsRetriesEveryOperation(String operation, boolean idempotent, Map<String, Object> params) {
        alwaysAnswer(503);

        assertThatThrownBy(() -> client(true).execute(params, true)).isInstanceOf(GoogleApiException.class);

        assertThat(apiRequests()).as("API requests of %s", operation).isEqualTo(1 + MAX_RETRIES);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void aRateLimitIsRetriedForEveryOperation(String operation, boolean idempotent, Map<String, Object> params) {
        alwaysAnswer(429);

        assertThatThrownBy(() -> client(false).execute(params, true)).isInstanceOf(GoogleApiException.class);

        assertThat(apiRequests()).as("API requests of %s", operation).isEqualTo(1 + MAX_RETRIES);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    void clientErrorsAreNeverRetried(String operation, boolean idempotent, Map<String, Object> params) {
        alwaysAnswer(400);

        assertThatThrownBy(() -> client(true).execute(params, true)).isInstanceOf(GoogleApiException.class);

        assertThat(apiRequests()).as("API requests of %s", operation).isEqualTo(1);
    }

    @org.junit.jupiter.api.Test
    void theTableCoversEveryOperation() {
        List<String> covered = operations().map(a -> (String) a.get()[0]).toList();
        assertThat(covered)
                .containsExactlyInAnyOrder(
                        "sheets.read",
                        "sheets.update",
                        "sheets.append",
                        "drive.upload",
                        "drive.download",
                        "drive.list",
                        "drive.create-folder",
                        "drive.share",
                        "gmail.send");
    }
}
