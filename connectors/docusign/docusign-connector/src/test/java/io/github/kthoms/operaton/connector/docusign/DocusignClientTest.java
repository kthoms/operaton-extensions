/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.put;
import static com.github.tomakehurst.wiremock.client.WireMock.putRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.ENVELOPE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.TEMPLATE;
import static io.github.kthoms.operaton.connector.docusign.TestSupport.api;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.kthoms.operaton.connector.docusign.internal.Json;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Round 1 (happy path), 2 (bad input, refused hosts, tokens) and 3 (429, 5xx, timeouts) against WireMock. */
class DocusignClientTest {

    private final List<Duration> sleeps = new ArrayList<>();
    private WireMockServer server;
    private MutableClock clock;
    private DocusignClient client;

    /** A clock the tests move forward. */
    static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-23T10:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @BeforeEach
    void start() {
        server = TestSupport.startServer();
        TestSupport.stubOAuth(server, 3600);
        clock = new MutableClock();
        client = new DocusignClient(TestSupport.config(server), clock, sleeps::add);
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private static EnvelopeRequest request(String transactionSeed) {
        return EnvelopeRequest.fromParameters(
                TEMPLATE,
                List.of(Map.of(
                        "roleName",
                        "Signer",
                        "name",
                        "Ada Lovelace",
                        "email",
                        "ada@example.test",
                        "tabs",
                        Map.of("amount", "42.50"))),
                "Please sign",
                null,
                true,
                transactionSeed);
    }

    // ---- round 1

    @Test
    void createsAnEnvelopeFromATemplateWithRolesAndTabValues() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                .willReturn(aResponse().withStatus(200).withBody("{\"resultSetSize\":\"0\"}")));
        server.stubFor(post(urlPathEqualTo(api("/envelopes")))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE
                                + "\",\"status\":\"sent\",\"statusDateTime\":\"2026-12-23T10:00:01Z\"}")));
        EnvelopeRequest request = request("job-1");

        EnvelopeSummary created = client.createEnvelope(request);

        assertThat(created.envelopeId()).isEqualTo(ENVELOPE);
        assertThat(created.status()).isEqualTo("sent");
        server.verify(
                1,
                postRequestedFor(urlPathEqualTo(api("/envelopes")))
                        .withHeader("Authorization", equalTo("Bearer tok-1"))
                        .withRequestBody(equalToJson("{\"templateId\":\"" + TEMPLATE + "\",\"status\":\"sent\","
                                + "\"transactionId\":\"" + request.transactionId()
                                + "\",\"emailSubject\":\"Please sign\","
                                + "\"templateRoles\":[{\"roleName\":\"Signer\",\"name\":\"Ada Lovelace\",\"email\":\"ada@example.test\","
                                + "\"tabs\":{\"textTabs\":[{\"tabLabel\":\"amount\",\"value\":\"42.50\"}]}}]}")));
    }

    @Test
    void theJwtAssertionIsSignedWithTheConfiguredKeyAndCarriesTheClaims() throws Exception {
        stubEnvelope();
        client.getEnvelope(ENVELOPE);

        String form = server.findAll(postRequestedFor(urlPathEqualTo("/oauth/token")))
                .get(0)
                .getBodyAsString();
        assertThat(form).startsWith("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=");
        String jwt = form.substring(form.indexOf("assertion=") + 10);
        String[] parts = jwt.split("\\.");
        Map<String, Object> header =
                Json.readObject(new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8));
        Map<String, Object> claims =
                Json.readObject(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
        assertThat(header).containsEntry("alg", "RS256");
        assertThat(claims)
                .containsEntry("iss", "integration-key")
                .containsEntry("sub", "user-guid")
                .containsEntry("aud", "127.0.0.1:" + server.port())
                .containsEntry("scope", "signature impersonation")
                .containsEntry("iat", clock.instant().getEpochSecond())
                .containsEntry("exp", clock.instant().getEpochSecond() + 600);
        Signature verify = Signature.getInstance("SHA256withRSA");
        verify.initVerify(TestSupport.KEYS.getPublic());
        verify.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.UTF_8));
        assertThat(verify.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    }

    @Test
    void theTokenIsCachedAndRenewedBeforeItExpires() {
        stubEnvelope();
        client.getEnvelope(ENVELOPE);
        client.getEnvelope(ENVELOPE);
        server.verify(1, postRequestedFor(urlPathEqualTo("/oauth/token")));

        clock.advance(Duration.ofSeconds(3600 - 30));
        client.getEnvelope(ENVELOPE);
        server.verify(2, postRequestedFor(urlPathEqualTo("/oauth/token")));
    }

    @Test
    void aUnauthorizedAnswerDropsTheTokenAndRepeatsTheCallOnce() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(401).withBody("{\"errorCode\":\"AUTHORIZATION_INVALID_TOKEN\"}")));
        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE))
                .isInstanceOf(DocusignApiException.class)
                .hasMessageContaining("401");
        server.verify(2, postRequestedFor(urlPathEqualTo("/oauth/token")));
        server.verify(2, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void readsTheStatusOfAnEnvelope() {
        server.stubFor(
                get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                        .willReturn(
                                aResponse()
                                        .withStatus(200)
                                        .withBody(
                                                "{\"envelopeId\":\"" + ENVELOPE
                                                        + "\",\"status\":\"voided\",\"statusChangedDateTime\":\"2026-12-23T11:00:00Z\",\"voidedReason\":\"typo\"}")));

        EnvelopeSummary summary = client.getEnvelope(ENVELOPE);

        assertThat(summary).isEqualTo(new EnvelopeSummary(ENVELOPE, "voided", "2026-12-23T11:00:00Z", "typo"));
    }

    @Test
    void downloadsTheCombinedPdf() {
        byte[] pdf = "%PDF-1.7 signed".getBytes(StandardCharsets.UTF_8);
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE + "/documents/combined")))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/pdf")
                        .withBody(pdf)));

        assertThat(client.downloadCombinedDocument(ENVELOPE)).isEqualTo(pdf);
        server.verify(getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE + "/documents/combined")))
                .withHeader("Accept", equalTo("application/pdf")));
    }

    @Test
    void voidsAnOpenEnvelopeAndTreatsAnAlreadyVoidedOneAsDone() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\"}")));
        server.stubFor(put(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(200).withBody("{\"envelopeId\":\"" + ENVELOPE + "\"}")));

        EnvelopeSummary voided = client.voidEnvelope(ENVELOPE, "wrong amount");

        assertThat(voided.status()).isEqualTo("voided");
        server.verify(
                1,
                putRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                        .withRequestBody(equalToJson("{\"status\":\"voided\",\"voidedReason\":\"wrong amount\"}")));

        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"voided\"}")));
        client.voidEnvelope(ENVELOPE, "wrong amount");
        server.verify(1, putRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    // ---- round 2

    @Test
    void aCompletedEnvelopeCannotBeVoided() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"completed\"}")));

        assertThatThrownBy(() -> client.voidEnvelope(ENVELOPE, "late"))
                .isInstanceOf(DocusignException.class)
                .hasMessageContaining("completed")
                .matches(e -> !((DocusignException) e).isRetryable());
        server.verify(0, putRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void aBaseUriOutsideTheAllowListIsRefusedBeforeAnyApiCall() {
        server.stubFor(get(urlPathEqualTo("/oauth/userinfo"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"accounts\":[{\"account_id\":\"" + TestSupport.ACCOUNT
                                + "\",\"base_uri\":\"http://evil.example.test\"}]}")));

        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE))
                .isInstanceOf(DocusignException.class)
                .hasMessageContaining("evil.example.test")
                .hasMessageContaining("allowed-hosts");
        server.verify(0, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void aUserWithoutAccessToTheAccountFails() {
        server.stubFor(get(urlPathEqualTo("/oauth/userinfo"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"accounts\":[{\"account_id\":\"other\",\"base_uri\":\"http://localhost\"}]}")));

        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE)).hasMessageContaining("no access to account");
    }

    @Test
    void consentRequiredIsReportedWithAHintAndWithoutSecrets() {
        server.stubFor(post(urlPathEqualTo("/oauth/token"))
                .willReturn(aResponse().withStatus(400).withBody("{\"error\":\"consent_required\"}")));

        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE))
                .isInstanceOf(DocusignApiException.class)
                .hasMessageContaining("consent_required")
                .hasMessageContaining("grant consent")
                .hasMessageNotContaining("BEGIN")
                .hasMessageNotContaining("assertion");
    }

    @Test
    void aTokenAnswerWithoutAccessTokenFailsLoudly() {
        server.stubFor(post(urlPathEqualTo("/oauth/token"))
                .willReturn(aResponse().withStatus(200).withBody("{\"expires_in\":3600}")));

        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE)).hasMessageContaining("no access_token");
    }

    @Test
    void invalidParametersAreRefusedBeforeAnyCall() {
        assertThatThrownBy(() -> client.getEnvelope("../../etc/passwd")).hasMessageContaining("GUID");
        assertThatThrownBy(() -> client.voidEnvelope(ENVELOPE, " ")).hasMessageContaining("reason");
        assertThatThrownBy(() -> EnvelopeRequest.fromParameters("nope", List.of(), null, null, null, "s"))
                .hasMessageContaining("templateId");
        assertThatThrownBy(() -> EnvelopeRequest.fromParameters(TEMPLATE, List.of(), null, null, null, "s"))
                .hasMessageContaining("at least one signer");
        assertThatThrownBy(() -> EnvelopeRequest.fromParameters(
                        TEMPLATE,
                        List.of(Map.of("roleName", "r", "name", "n", "email", "not-mail")),
                        null,
                        null,
                        null,
                        "s"))
                .hasMessageContaining("e-mail");
        assertThatThrownBy(() -> EnvelopeRequest.fromParameters(
                        TEMPLATE,
                        List.of(Map.of("roleName", "r", "name", "n", "email", "a@b.c", "bogus", "x")),
                        null,
                        null,
                        null,
                        "s"))
                .hasMessageContaining("unknown signer field");
        server.verify(0, postRequestedFor(urlPathEqualTo("/oauth/token")));
    }

    @Test
    void controlCharactersOfProcessVariablesNeverReachAnExceptionMessage() {
        Map<String, Object> signer =
                new java.util.LinkedHashMap<>(Map.of("roleName", "r", "name", "n", "email", "a@b.c"));
        signer.put("evil\r\nERROR forged", "x");
        assertThatThrownBy(() -> EnvelopeRequest.fromParameters(TEMPLATE, List.of(signer), null, null, null, "s"))
                .hasMessageContaining("unknown signer field 'evil__ERROR forged'")
                .matches(e -> !e.getMessage().matches("(?s).*\\p{Cntrl}.*"));
        Map<String, Object> tabs = new java.util.HashMap<>();
        tabs.put("tab\nforged", null);
        Map<String, Object> withTab =
                new java.util.LinkedHashMap<>(Map.of("roleName", "r", "name", "n", "email", "a@b.c"));
        withTab.put("tabs", tabs);
        assertThatThrownBy(() -> EnvelopeRequest.fromParameters(TEMPLATE, List.of(withTab), null, null, null, "s"))
                .hasMessageContaining("the value of tab 'tab_forged' must not be null")
                .matches(e -> !e.getMessage().matches("(?s).*\\p{Cntrl}.*"));
    }

    @Test
    void theSessionRecordNeverPrintsTheToken() throws Exception {
        Class<?> session = Class.forName(DocusignClient.class.getName() + "$Session");
        var ctor = session.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object value = ctor.newInstance("secret-token-value", java.time.Instant.EPOCH, "https://x.docusign.net");
        assertThat(value.toString()).doesNotContain("secret-token-value").contains("token=****");
    }

    @Test
    void aDocumentOverTheCapIsRefused() {
        DocusignConfig config = TestSupport.config(server);
        config.setMaxDocumentBytes(10);
        DocusignClient small = new DocusignClient(config, clock, sleeps::add);
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE + "/documents/combined")))
                .willReturn(aResponse().withStatus(200).withBody(new byte[11])));

        assertThatThrownBy(() -> small.downloadCombinedDocument(ENVELOPE))
                .hasMessageContaining("larger than the allowed 10 bytes")
                .matches(e -> !((DocusignException) e).isRetryable());
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE + "/documents/combined")))
                .willReturn(aResponse().withStatus(200).withBody(new byte[10])));
        assertThat(small.downloadCombinedDocument(ENVELOPE)).hasSize(10);
    }

    @Test
    void theConfigurationIsValidatedAtConstruction() {
        DocusignConfig config = new DocusignConfig();
        assertThatThrownBy(() -> new DocusignClient(config))
                .hasMessageContaining("account-id is required")
                .hasMessageContaining("private-key is required");
        DocusignConfig badKey = TestSupport.config(server);
        badKey.setPrivateKey("-----BEGIN PRIVATE KEY-----\nbm90IGEga2V5\n-----END PRIVATE KEY-----");
        assertThatThrownBy(() -> new DocusignClient(badKey)).hasMessageContaining("not a valid RSA private key");
        DocusignConfig badAuth = TestSupport.config(server);
        badAuth.setAuthHost("evil.example.test");
        assertThatThrownBy(() -> new DocusignClient(badAuth)).hasMessageContaining("OAuth host");
        DocusignConfig toString = TestSupport.config(server);
        assertThat(toString.toString())
                .doesNotContain("BEGIN")
                .doesNotContain(TestSupport.HMAC_KEY)
                .contains("privateKey=***");
    }

    // ---- round 3

    private void stub429Then200(String retryAfter) {
        stubEnvelope();
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .inScenario("rate")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", retryAfter)
                        .withBody("{\"errorCode\":\"HOURLY_APICALL_LIMIT_EXCEEDED\"}"))
                .willSetStateTo("ok"));
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .inScenario("rate")
                .whenScenarioStateIs("ok")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\"}")));
    }

    @Test
    void aRetryAfterWithinMaxRetryWaitIsHonouredAndTheCallRetried() {
        stub429Then200("3");

        assertThat(client.getEnvelope(ENVELOPE).status()).isEqualTo("sent");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    void aRetryAfterExactlyAtMaxRetryWaitIsStillHonoured() {
        stub429Then200("10"); // the default max-retry-wait
        DocusignConfig config = TestSupport.config(server);
        config.setMaxCallDuration(Duration.ofMinutes(1)); // room for a 10 s wait and one more attempt
        DocusignClient patient = new DocusignClient(config, clock, sleeps::add);

        assertThat(patient.getEnvelope(ENVELOPE).status()).isEqualTo("sent");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(10));
    }

    @Test
    void aRetryAfterOneSecondAboveMaxRetryWaitFailsAtOnceWithoutSleeping() {
        stub429Then200("11");

        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE))
                .isInstanceOfSatisfying(DocusignApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(429);
                    assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(11));
                    assertThat(e.getMessage()).contains("max-retry-wait").contains("HOURLY_APICALL_LIMIT_EXCEEDED");
                })
                .isNotInstanceOf(org.operaton.bpm.engine.delegate.BpmnError.class);
        assertThat(sleeps).isEmpty();
        server.verify(1, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    private static String httpDate(Instant at) {
        return java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(at.atZone(ZoneOffset.UTC));
    }

    private List<ch.qos.logback.classic.spi.ILoggingEvent> warningsDuring(Runnable call) {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                io.github.kthoms.operaton.connector.docusign.internal.DocusignHttp.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            call.run();
            return appender.list.stream()
                    .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                    .toList();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void anHttpDateRetryAfterWithinMaxRetryWaitIsWaitedAgainstTheInjectedClock() {
        stub429Then200(httpDate(clock.instant().plusSeconds(4)));

        assertThat(client.getEnvelope(ENVELOPE).status()).isEqualTo("sent");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(4));
    }

    @Test
    void anHttpDateRetryAfterInThePastIsAWaitOfZero() {
        stub429Then200(httpDate(clock.instant().minusSeconds(60)));

        assertThat(client.getEnvelope(ENVELOPE).status()).isEqualTo("sent");
        assertThat(sleeps).containsExactly(Duration.ZERO);
    }

    @Test
    void anHttpDateRetryAfterBeyondMaxRetryWaitFailsAtOnceWithoutSleeping() {
        stub429Then200(httpDate(clock.instant().plusSeconds(120)));

        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE)).isInstanceOfSatisfying(DocusignApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(429);
            assertThat(e.getRetryAfter()).isEqualTo(Duration.ofSeconds(120));
            assertThat(e.getMessage()).contains("max-retry-wait");
        });
        assertThat(sleeps).isEmpty();
        server.verify(1, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void anUnparseableRetryAfterIsWarnedAboutAndTheBackoffDecides() {
        stub429Then200("soon, please");

        var warnings = warningsDuring(
                () -> assertThat(client.getEnvelope(ENVELOPE).status()).isEqualTo("sent"));

        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0).getFormattedMessage())
                .contains("Retry-After")
                .doesNotContain("soon");
        assertThat(sleeps).containsExactly(Duration.ofMillis(500));
    }

    @Test
    void aNegativeRetryAfterIsWarnedAboutAndTheBackoffDecides() {
        stub429Then200("-5");

        var warnings = warningsDuring(
                () -> assertThat(client.getEnvelope(ENVELOPE).status()).isEqualTo("sent"));

        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0).getFormattedMessage()).contains("negative Retry-After");
        assertThat(sleeps).containsExactly(Duration.ofMillis(500));
    }

    @Test
    void aBackoffLongerThanMaxRetryWaitFailsAtOnceToo() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(503)));
        DocusignConfig config = TestSupport.config(server);
        config.setMaxRetryWait(Duration.ofMillis(400)); // the first backoff is 500 ms
        DocusignClient strict = new DocusignClient(config, clock, sleeps::add);

        assertThatThrownBy(() -> strict.getEnvelope(ENVELOPE)).isInstanceOf(DocusignApiException.class);
        assertThat(sleeps).isEmpty();
        server.verify(1, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void a5xxThatKeepsComingFailsAfterTheRetriesAsARetryableError() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(503).withBody("<html>down</html>")));

        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE)).isInstanceOfSatisfying(DocusignApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(503);
            assertThat(e.isRetryable()).isTrue();
        });
        server.verify(3, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
        assertThat(sleeps).hasSize(2);
    }

    @Test
    void withoutRetryAfterTheBackoffStartsAtRetryDelayAndDoubles() {
        assertThat(new DocusignConfig().getRetryDelay()).isEqualTo(Duration.ofMillis(500));
        DocusignConfig config = TestSupport.config(server);
        config.setRetryDelay(Duration.ofMillis(200));
        DocusignClient quick = new DocusignClient(config, clock, sleeps::add);
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> quick.getEnvelope(ENVELOPE)).isInstanceOf(DocusignApiException.class);
        assertThat(sleeps).containsExactly(Duration.ofMillis(200), Duration.ofMillis(400));

        config.setRetryDelay(Duration.ZERO);
        assertThatThrownBy(config::validate).hasMessageContaining("retry-delay must be a positive duration");
    }

    @Test
    void aClientErrorIsNotRetried() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withBody("{\"errorCode\":\"ENVELOPE_DOES_NOT_EXIST\",\"message\":\"gone\"}")));

        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE)).isInstanceOfSatisfying(DocusignApiException.class, e -> {
            assertThat(e.getErrorCode()).isEqualTo("ENVELOPE_DOES_NOT_EXIST");
            assertThat(e.isRetryable()).isFalse();
        });
        assertThat(sleeps).isEmpty();
    }

    @Test
    void aSlowAnswerEndsAtTheRequestTimeoutAndIsRetried() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(200).withFixedDelay(5000).withBody("{}")));
        DocusignConfig config = TestSupport.config(server);
        config.setRequestTimeout(Duration.ofMillis(300));
        config.setMaxCallDuration(Duration.ofSeconds(5));
        config.setMaxRetries(1);
        DocusignClient fast = new DocusignClient(config, clock, sleeps::add);

        long start = System.nanoTime();
        assertThatThrownBy(() -> fast.getEnvelope(ENVELOPE))
                .isInstanceOf(DocusignException.class)
                .hasMessageContaining("request took longer")
                .matches(e -> ((DocusignException) e).isRetryable());
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
        assertThat(sleeps).hasSize(1);
        server.verify(2, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void aBodyThatStallsAfterTheHeadersFailsAtTheRequestTimeout() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\"}")
                        .withChunkedDribbleDelay(10, 4000)));
        DocusignConfig config = TestSupport.config(server);
        config.setRequestTimeout(Duration.ofMillis(500));
        config.setMaxRetries(0);
        DocusignClient fast = new DocusignClient(config, clock, sleeps::add);

        long start = System.nanoTime();
        assertThatThrownBy(() -> fast.getEnvelope(ENVELOPE)).hasMessageContaining("request took longer");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void retriesThatWouldPassMaxCallDurationAreNotMadeAndTheCallFailsWithinTheBudget() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(503).withBody("{\"errorCode\":\"SERVICE_UNAVAILABLE\"}")));
        DocusignConfig config = TestSupport.config(server);
        config.setRequestTimeout(Duration.ofSeconds(1));
        config.setMaxCallDuration(Duration.ofSeconds(3));
        config.setMaxRetries(5);
        config.setMaxRetryWait(Duration.ofSeconds(10));
        DocusignClient bounded = new DocusignClient(config, clock, sleeps::add);

        long start = System.nanoTime();
        assertThatThrownBy(() -> bounded.getEnvelope(ENVELOPE))
                .isInstanceOfSatisfying(
                        DocusignApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(503));
        // backoffs 0.5 s, 1 s, then 2 s: 1.5 s waited plus 2 s for the next attempt does not fit into 3 s
        assertThat(sleeps).containsExactly(Duration.ofMillis(500), Duration.ofSeconds(1));
        server.verify(3, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
    }

    @Test
    void theTokenAndUserinfoRequestsCountAgainstMaxCallDuration() {
        server.stubFor(post(urlPathEqualTo("/oauth/token"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withFixedDelay(800)
                        .withBody("{\"access_token\":\"tok-1\",\"token_type\":\"Bearer\",\"expires_in\":3600}")));
        server.stubFor(get(urlPathEqualTo("/oauth/userinfo"))
                .willReturn(aResponse().withStatus(200).withFixedDelay(800).withBody("{}")));
        stubEnvelope();
        DocusignConfig config = TestSupport.config(server);
        config.setRequestTimeout(Duration.ofSeconds(1));
        config.setMaxCallDuration(Duration.ofMillis(1500));
        DocusignClient bounded = new DocusignClient(config, clock, sleeps::add);

        long start = System.nanoTime();
        assertThatThrownBy(() -> bounded.getEnvelope(ENVELOPE)).hasMessageContaining("request took longer");
        // the token took 0.8 s, so userinfo had 0.7 s left of the 1.5 s: it is cut there, and no retry fits
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2500));
        assertThat(sleeps).isEmpty();
        server.verify(0, getRequestedFor(urlPathEqualTo(api("/envelopes/" + ENVELOPE))));
    }

    @Test
    void anOAuthTokenEndpointThatAnswers5xxIsRetried() {
        stubEnvelope();
        server.stubFor(post(urlPathEqualTo("/oauth/token"))
                .inScenario("token")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(503).withBody("{\"error\":\"unavailable\"}"))
                .willSetStateTo("up"));

        assertThat(client.getEnvelope(ENVELOPE).status()).isEqualTo("sent");

        server.verify(2, postRequestedFor(urlPathEqualTo("/oauth/token")));
        assertThat(sleeps).hasSize(1);
    }

    @Test
    void anExistingEnvelopeOfTheTransactionIsReturnedWhateverItsStatusAndNothingIsCreated() {
        for (String status : List.of("voided", "completed", "declined", "created")) {
            server.resetRequests();
            server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                    .willReturn(aResponse()
                            .withStatus(200)
                            .withBody("{\"resultSetSize\":\"1\",\"envelopes\":[{\"envelopeId\":\"" + ENVELOPE
                                    + "\",\"status\":\"" + status + "\"}]}")));

            EnvelopeSummary found = client.createEnvelope(request("job-" + status));

            assertThat(found.envelopeId()).isEqualTo(ENVELOPE);
            assertThat(found.status()).isEqualTo(status);
            server.verify(0, postRequestedFor(urlPathEqualTo(api("/envelopes"))));
        }
    }

    @Test
    void allowInsecureHttpIsLoggedAsAWarningAtStartupAndOnlyThen() {
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(DocusignClient.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new DocusignClient(TestSupport.config(server), clock, sleeps::add);
            assertThat(appender.list).anySatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
                assertThat(event.getFormattedMessage()).contains("allow-insecure-http");
            });
            appender.list.clear();
            DocusignConfig secure = TestSupport.config(server);
            secure.setAllowInsecureHttp(false);
            secure.setAuthHost("account-d.docusign.com");
            secure.setAllowedHosts(List.of("*.docusign.com"));
            new DocusignClient(secure, clock, sleeps::add);
            assertThat(appender.list).isEmpty();
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void aRetriedCreateFindsTheEnvelopeTheFirstAttemptMadeInsteadOfCreatingAnother() {
        // attempt 1: no envelope yet, the POST fails with a 503 although DocuSign created it; attempt 2 finds it
        server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                .inScenario("create")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(200).withBody("{\"resultSetSize\":\"0\"}")));
        server.stubFor(post(urlPathEqualTo(api("/envelopes")))
                .inScenario("create")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("created"));
        server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                .inScenario("create")
                .whenScenarioStateIs("created")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"resultSetSize\":\"1\",\"envelopes\":[{\"envelopeId\":\"" + ENVELOPE
                                + "\",\"status\":\"sent\"}]}")));

        EnvelopeRequest request = request("job-7");
        EnvelopeSummary created = client.createEnvelope(request);

        assertThat(created.envelopeId()).isEqualTo(ENVELOPE);
        server.verify(1, postRequestedFor(urlPathEqualTo(api("/envelopes"))));
        server.verify(getRequestedFor(urlPathEqualTo(api("/envelopes")))
                .withQueryParam("transaction_ids", equalTo(request.transactionId())));
    }

    @Test
    void theSameSeedGivesTheSameTransactionIdAndAnotherSeedAnotherOne() {
        assertThat(request("a").transactionId())
                .isEqualTo(request("a").transactionId())
                .isNotEqualTo(request("b").transactionId());
    }

    private void stubEnvelope() {
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\"}")));
    }

    @Test
    void aTransactionLookupWhoseEnvelopesFieldIsNotAListFailsAndCreatesNothing() {
        server.stubFor(post(urlPathEqualTo(api("/envelopes")))
                .willReturn(aResponse()
                        .withStatus(201)
                        .withBody("{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\"}")));
        for (String shape : List.of("\"x\"", "{}", "42", "true", "[\"x\"]")) {
            server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                    .willReturn(aResponse().withStatus(200).withBody("{\"envelopes\":" + shape + "}")));

            assertThatThrownBy(() -> client.createEnvelope(request("shape-" + shape)))
                    .as("envelopes = %s", shape)
                    .isInstanceOf(DocusignException.class)
                    .hasMessageContaining("unexpected shape");
        }
        server.verify(0, postRequestedFor(urlPathEqualTo(api("/envelopes"))));

        // the legal "none found" answers still create: the field left out, and an empty list
        for (String none : List.of("{\"resultSetSize\":\"0\"}", "{\"envelopes\":[]}")) {
            server.stubFor(get(urlPathEqualTo(api("/envelopes")))
                    .willReturn(aResponse().withStatus(200).withBody(none)));
            assertThat(client.createEnvelope(request("none-" + none)).envelopeId())
                    .isEqualTo(ENVELOPE);
        }
        server.verify(2, postRequestedFor(urlPathEqualTo(api("/envelopes"))));
    }

    @Test
    void anApiAnswerIsReadUpToTheJsonCapAndRefusedOneByteOver() {
        int cap = 2 * 1024 * 1024;
        String base = "{\"envelopeId\":\"" + ENVELOPE + "\",\"status\":\"sent\",\"pad\":\"\"}";
        String atCap = base.replace("\"pad\":\"\"", "\"pad\":\"" + "x".repeat(cap - base.length()) + "\"");
        assertThat(atCap.getBytes(StandardCharsets.UTF_8)).hasSize(cap);
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(200).withBody(atCap)));
        assertThat(client.getEnvelope(ENVELOPE).status()).isEqualTo("sent");

        String overCap = atCap.replace("\"pad\":\"", "\"pad\":\"x");
        assertThat(overCap.getBytes(StandardCharsets.UTF_8)).hasSize(cap + 1);
        server.stubFor(get(urlPathEqualTo(api("/envelopes/" + ENVELOPE)))
                .willReturn(aResponse().withStatus(200).withBody(overCap)));
        assertThatThrownBy(() -> client.getEnvelope(ENVELOPE))
                .isInstanceOf(DocusignException.class)
                .hasMessageContaining("larger than the allowed " + cap + " bytes");
    }
}
