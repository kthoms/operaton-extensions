/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The HTTP boundary: requests against a real HTTP server that speaks the Bot API. */
class TelegramClientTest {

    private static final String TOKEN = "123456:very-secret-token";
    private static final FakeBotApi API = new FakeBotApi();

    private final List<Duration> sleeps = new ArrayList<>();
    private TelegramBotConfig config;
    private TelegramClient client;

    @AfterAll
    static void stop() {
        API.close();
    }

    @BeforeEach
    void setUp() {
        API.reset();
        sleeps.clear();
        config = Engines.bot(API, TOKEN);
        config.setMaxRetries(2);
        config.setRetryDelay(Duration.ofSeconds(3));
        config.setMaxRetryWait(Duration.ofSeconds(10));
        client = new TelegramClient("main", config, sleeps::add);
    }

    private TelegramCall send(String text) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("chat_id", 42L);
        fields.put("text", text);
        return new TelegramCall(TelegramOperation.SEND_MESSAGE, null, fields, null, Set.of());
    }

    @Test
    void sendMessagePostsJsonToTheBotPathAndReturnsTheResult() {
        Object result = client.execute(send("Grüße \"quoted\"\nline 2"));

        FakeBotApi.Call call = API.calls("sendMessage").get(0);
        assertThat(call.token()).isEqualTo(TOKEN);
        assertThat(call.contentType()).isEqualTo("application/json; charset=utf-8");
        assertThat(call.text()).isEqualTo("{\"chat_id\":42,\"text\":\"Grüße \\\"quoted\\\"\\nline 2\"}");
        assertThat(result).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) result).get("message_id")).isEqualTo(101L);
    }

    @Test
    void anErrorAnswerBecomesATelegramApiExceptionWithCodeAndDescriptionButNoToken() {
        API.script(
                "sendMessage",
                403,
                "{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user " + TOKEN
                        + "\"}");

        assertThatThrownBy(() -> client.execute(send("hi"))).isInstanceOfSatisfying(TelegramApiException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(403);
            assertThat(e.description()).isEqualTo("Forbidden: bot was blocked by the user ***");
            assertThat(e.retryable()).isFalse();
            assertThat(e.getMessage())
                    .isEqualTo("Telegram bot 'main': sendMessage failed with HTTP 403:"
                            + " Forbidden: bot was blocked by the user ***")
                    .doesNotContain(TOKEN);
        });
    }

    @Test
    void floodControlIsRetriedAfterTheWaitTelegramAsksFor() {
        API.script(
                "sendMessage",
                429,
                "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests: retry after 4\","
                        + "\"parameters\":{\"retry_after\":4}}");

        Object result = client.execute(send("hi"));

        assertThat(sleeps).containsExactly(Duration.ofSeconds(4));
        assertThat(API.calls("sendMessage")).hasSize(2);
        assertThat(result).isInstanceOf(Map.class);
    }

    @Test
    void floodControlWithoutRetryAfterWaitsTheConfiguredDelay() {
        API.script("sendMessage", 429, "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\"}");

        client.execute(send("hi"));

        assertThat(sleeps).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    void floodControlThatPersistsFailsAfterTheConfiguredRetries() {
        String flood = "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\","
                + "\"parameters\":{\"retry_after\":1}}";
        API.script("sendMessage", 429, flood);
        API.script("sendMessage", 429, flood);
        API.script("sendMessage", 429, flood);

        assertThatThrownBy(() -> client.execute(send("hi"))).isInstanceOfSatisfying(TelegramApiException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(429);
            assertThat(e.retryable()).isTrue();
            assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(1));
            assertThat(e.getMessage()).contains("is still rate limited after 2 retries");
        });
        assertThat(API.calls("sendMessage")).hasSize(3);
        assertThat(sleeps).hasSize(2);
    }

    private static String flood(int retryAfter) {
        return "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests\","
                + "\"parameters\":{\"retry_after\":" + retryAfter + "}}";
    }

    @ParameterizedTest(name = "retry_after {0}s with max-retry-wait 10s: waited out {1}")
    @CsvSource({"9, true", "10, true", "11, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        API.script("sendMessage", 429, flood(retryAfter));

        if (waitedOut) {
            client.execute(send("hi"));
            assertThat(sleeps).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> client.execute(send("hi")))
                    .isInstanceOf(TelegramApiException.class)
                    .hasMessageContaining("more than max-retry-wait PT10S");
            assertThat(sleeps).isEmpty();
            assertThat(API.calls("sendMessage")).hasSize(1);
        }
    }

    @ParameterizedTest(name = "max-call-duration {0}s, request-timeout 5s, retry_after 6s: {1} wait(s)")
    @CsvSource({"5, 0", "10, 0", "13, 1", "16, 1", "19, 2"})
    void aRetryStartsOnlyWhenItCanFinishInsideMaxCallDuration(int maxCallSeconds, int expectedWaits) {
        for (int i = 0; i < 11; i++) {
            API.script("sendMessage", 429, flood(6));
        }
        config.setMaxRetries(10);
        config.setMaxRetryWait(Duration.ofSeconds(30));
        config.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));
        client = new TelegramClient("main", config, sleeps::add);

        assertThatThrownBy(() -> client.execute(send("hi")))
                .isInstanceOf(TelegramApiException.class)
                .hasMessageContaining("max-call-duration");

        // each retry adds 6s of waiting and needs one more request-timeout (5s) to be able to finish; the real time of
        // the attempts (a few ms) is why the limits sit two seconds above the sums 11, 17
        assertThat(sleeps).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        assertThat(API.calls("sendMessage")).hasSize(expectedWaits + 1);
    }

    @Test
    void aWaitLongerThanMaxRetryWaitFailsWithoutWaiting() {
        API.script(
                "sendMessage",
                429,
                "{\"ok\":false,\"error_code\":429,\"description\":\"Too Many Requests: retry after 600\","
                        + "\"parameters\":{\"retry_after\":600}}");

        assertThatThrownBy(() -> client.execute(send("hi")))
                .isInstanceOf(TelegramApiException.class)
                .hasMessageContaining("asks to wait PT10M, more than max-retry-wait PT10S");
        assertThat(sleeps).isEmpty();
        assertThat(API.calls("sendMessage")).hasSize(1);
    }

    @Test
    void maxRetriesZeroTurnsTheRetryOff() {
        config.setMaxRetries(0);
        client = new TelegramClient("main", config, sleeps::add);
        API.script("sendMessage", 429, "{\"ok\":false,\"error_code\":429,\"description\":\"x\"}");

        assertThatThrownBy(() -> client.execute(send("hi")))
                .hasMessageContaining("is still rate limited after 0 retries");
        assertThat(sleeps).isEmpty();
    }

    @Test
    void aServerErrorIsNotRetriedBecauseTheCallMayHaveBeenCarriedOut() {
        API.script("sendMessage", 500, "{\"ok\":false,\"error_code\":500,\"description\":\"Internal Server Error\"}");

        assertThatThrownBy(() -> client.execute(send("hi"))).isInstanceOfSatisfying(TelegramApiException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(500);
            assertThat(e.retryable()).isTrue();
        });
        assertThat(API.calls("sendMessage")).hasSize(1);
    }

    @Test
    void anAnswerThatIsNotJsonIsAnErrorWithTheHttpStatus() {
        API.script("sendMessage", 502, "<html>Bad Gateway</html>");

        assertThatThrownBy(() -> client.execute(send("hi"))).isInstanceOfSatisfying(TelegramApiException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(502);
            assertThat(e.description()).isEmpty();
            assertThat(e.getMessage()).isEqualTo("Telegram bot 'main': sendMessage failed with HTTP 502");
        });
    }

    @Test
    void anOkAnswerWithoutResultIsAnError() {
        API.script("sendMessage", 200, "{\"ok\":true}");

        assertThatThrownBy(() -> client.execute(send("hi"))).hasMessageContaining("has no result");
    }

    @Test
    void anHttpErrorWithOkTrueIsStillAnError() {
        API.script("sendMessage", 500, "{\"ok\":true,\"result\":true}");

        assertThatThrownBy(() -> client.execute(send("hi")))
                .isInstanceOfSatisfying(
                        TelegramApiException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(500));
    }

    @Test
    void aStalledAnswerFailsAtTheRequestTimeoutAndLeaksNoToken() {
        config.setRequestTimeout(Duration.ofMillis(300));
        client = new TelegramClient("main", config, sleeps::add);
        API.script("sendMessage", 200, "{\"ok\":true,\"result\":{}}", 2000);

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.execute(send("hi")))
                .isInstanceOf(TelegramException.class)
                .hasMessageContaining("Cannot call sendMessage of bot 'main': HttpTimeoutException")
                .hasMessageNotContaining(TOKEN);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(1500));
    }

    @Test
    void aRefusedConnectionFailsWithTheExceptionTypeOnly() {
        TelegramBotConfig dead = Engines.bot(API, TOKEN);
        dead.setBaseUrl("http://127.0.0.1:1");
        TelegramClient deadClient = new TelegramClient("main", dead, sleeps::add);

        assertThatThrownBy(() -> deadClient.execute(send("hi")))
                .isInstanceOf(TelegramException.class)
                .hasMessageContaining("Cannot call sendMessage of bot 'main': ConnectException")
                .hasMessageNotContaining(TOKEN);
    }

    @Test
    void uploadsAreMultipartWithEveryFieldAndTheFile() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("chat_id", 42L);
        fields.put("caption", "Q3 \"report\"");
        fields.put("reply_markup", Map.of("inline_keyboard", List.of()));
        TelegramCall.Upload upload =
                new TelegramCall.Upload("document", "PDFDATA".getBytes(), "re\"port\r\n.pdf", "application/pdf");

        Object result =
                client.execute(new TelegramCall(TelegramOperation.SEND_DOCUMENT, null, fields, upload, Set.of()));

        FakeBotApi.Call call = API.calls("sendDocument").get(0);
        assertThat(call.contentType()).startsWith("multipart/form-data; boundary=operaton-");
        String boundary = call.contentType().substring(call.contentType().indexOf("boundary=") + 9);
        assertThat(call.text())
                .isEqualTo("--" + boundary + "\r\nContent-Disposition: form-data; name=\"chat_id\"\r\n\r\n42\r\n"
                        + "--" + boundary
                        + "\r\nContent-Disposition: form-data; name=\"caption\"\r\n\r\nQ3 \"report\"\r\n"
                        + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"reply_markup\"\r\n\r\n"
                        + "{\"inline_keyboard\":[]}\r\n"
                        + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"document\";"
                        + " filename=\"re_port__.pdf\"\r\nContent-Type: application/pdf\r\n\r\nPDFDATA\r\n"
                        + "--" + boundary + "--\r\n");
        assertThat(result).isInstanceOf(Map.class);
    }

    @Test
    void getUpdatesSendsOffsetTimeoutLimitAndAllowedUpdates() {
        API.addUpdate("{\"update_id\":7,\"message\":{\"text\":\"a\"}}");
        API.addUpdate("{\"update_id\":8,\"message\":{\"text\":\"b\"}}");
        config.setPollLimit(1);
        client = new TelegramClient("main", config, sleeps::add);

        List<Map<String, Object>> updates = client.getUpdates(7L, List.of("message", "callback_query"));

        assertThat(updates).hasSize(1);
        assertThat(updates.get(0).get("update_id")).isEqualTo(7L);
        assertThat(API.calls("getUpdates").get(0).text())
                .isEqualTo(
                        "{\"offset\":7,\"timeout\":0,\"limit\":1,\"allowed_updates\":[\"message\",\"callback_query\"]}");
    }

    @Test
    void theRequestTimeoutOfALongPollIncludesThePollTimeout() {
        config.setRequestTimeout(Duration.ofMillis(200));
        config.setPollTimeout(Duration.ofSeconds(1));
        client = new TelegramClient("main", config, sleeps::add);
        API.script("getUpdates", 200, "{\"ok\":true,\"result\":[]}", 700);

        assertThat(client.getUpdates(null, List.of("message"))).isEmpty();
        assertThat(API.calls("getUpdates").get(0).text()).contains("\"timeout\":1");
    }

    @Test
    void setWebhookSendsTheUrlTheSecretAndTheUpdateTypes() {
        client.setWebhook("https://bots.example/telegram/webhook/ops", "s3cret_-", List.of("callback_query"));

        assertThat(API.calls("setWebhook").get(0).text())
                .isEqualTo("{\"url\":\"https://bots.example/telegram/webhook/ops\",\"secret_token\":\"s3cret_-\","
                        + "\"allowed_updates\":[\"callback_query\"]}");
    }

    @Test
    void anAnswerLargerThanTheCapFailsTheCallWithoutTheToken() {
        API.script("sendMessage", 200, "{\"ok\":true,\"result\":\"" + "x".repeat(8 * 1024 * 1024) + "\"}");

        assertThatThrownBy(() -> client.execute(send("hi")))
                .isInstanceOf(TelegramException.class)
                .hasMessage("Telegram bot 'main': the answer to sendMessage is larger than 8388608 bytes;"
                        + " it was not read further")
                .satisfies(e -> assertThat(e.toString()).doesNotContain(TOKEN));
    }

    @Test
    void anAnswerJustBelowTheCapIsRead() {
        String prefix = "{\"ok\":true,\"result\":\"";
        String suffix = "\"}";
        int fill = 8 * 1024 * 1024 - prefix.length() - suffix.length();
        API.script("sendMessage", 200, prefix + "y".repeat(fill) + suffix);

        assertThat(client.execute(send("hi"))).isEqualTo("y".repeat(fill));
    }

    @Test
    void changingTheCallersConfigAfterConstructionDoesNotRedirectTheTokenOrBypassValidation() {
        // a setter call or property refresh on the validated object: an unchecked URL and another token
        config.setBaseUrl("http://attacker.example.test");
        config.setToken("999:other-token");
        client.config().setToken("888:changed-through-the-getter");

        client.execute(send("hi"));

        assertThat(API.calls("sendMessage")).hasSize(1);
        assertThat(API.calls("sendMessage").get(0).token()).isEqualTo(TOKEN);
        assertThat(client.config().getToken()).isEqualTo(TOKEN);
    }

    @Test
    void aClientRefusesAnInvalidConfigurationAtConstruction() {
        config.setBaseUrl("http://attacker.example.test");

        assertThatThrownBy(() -> new TelegramClient("main", config, sleeps::add))
                .isInstanceOf(TelegramException.class)
                .hasMessageStartingWith("Telegram bot 'main': base-url must be an https URL");
    }
}
