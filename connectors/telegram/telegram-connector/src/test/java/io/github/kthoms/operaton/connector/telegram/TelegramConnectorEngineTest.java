/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricActivityInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;

/** The {@code telegram} connector and the delegate run from BPMN in an embedded engine against a Bot API server. */
class TelegramConnectorEngineTest {

    private static final String MAIN_TOKEN = "111111:main-token";
    private static final String OTHER_TOKEN = "222222:other-token";
    private static final FakeBotApi API = new FakeBotApi();

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .configurator(configuration -> {
                TelegramBotConfig main = Engines.bot(API, MAIN_TOKEN);
                main.setDefaultChatId("-1001");
                TelegramConnectorPlugin plugin = new TelegramConnectorPlugin();
                Map<String, TelegramBotConfig> bots = new LinkedHashMap<>();
                bots.put("main", main);
                bots.put("other", Engines.bot(API, OTHER_TOKEN));
                plugin.setBots(bots);
                plugin.setDefaultBot("main");
                configuration.getProcessEnginePlugins().add(plugin);
            })
            .build();

    @AfterAll
    static void stop() {
        API.close();
    }

    @BeforeEach
    void deploy() {
        API.reset();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/telegram-call.bpmn")
                .addClasspathResource("bpmn/telegram-keyboard.bpmn")
                .addClasspathResource("bpmn/telegram-photo.bpmn")
                .addClasspathResource("bpmn/telegram-forbidden.bpmn")
                .addClasspathResource("bpmn/telegram-delegate.bpmn")
                .deploy();
    }

    private static Map<String, Object> call(Object... keyValues) {
        Map<String, Object> variables = new HashMap<>();
        for (String name : List.of(
                "cfg",
                "method",
                "chatId",
                "messageId",
                "text",
                "parseMode",
                "inlineKeyboard",
                "document",
                "photo",
                "fileName",
                "caption",
                "callbackQueryId",
                "bpmnErrorOn")) {
            variables.put(name, null);
        }
        for (int i = 0; i < keyValues.length; i += 2) {
            variables.put((String) keyValues[i], keyValues[i + 1]);
        }
        return variables;
    }

    private ProcessInstance start(String key, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private Object historic(ProcessInstance instance, String name) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult()
                .getValue();
    }

    @Test
    void anInlineKeyboardWrittenInTheModelIsSentAndTheResultIsMapped() {
        ProcessInstance instance = start("telegram-keyboard", Map.of("orderId", "4711"));

        FakeBotApi.Call sent = API.calls("sendMessage").get(0);
        assertThat(sent.token()).isEqualTo(MAIN_TOKEN);
        assertThat(sent.text())
                .isEqualTo("{\"chat_id\":-1001234,\"text\":\"Approve order 4711?\",\"parse_mode\":\"HTML\","
                        + "\"reply_markup\":{\"inline_keyboard\":[[{\"text\":\"Approve\",\"callback_data\":\"approve:4711\"},"
                        + "{\"text\":\"Reject\",\"callback_data\":\"reject:4711\"}]]}}");
        assertThat(historic(instance, "askedMessageId")).isEqualTo(101L);
        assertThat(historic(instance, "askedChatId")).isEqualTo(-1001234L);
        assertThat(historic(instance, "askedDate")).isEqualTo(1700000000L);
    }

    @Test
    void theDefaultBotAndItsDefaultChatApplyWhenTheCallNamesNone() {
        ProcessInstance instance = start("telegram-call", call("method", "sendMessage", "text", "Plain"));

        FakeBotApi.Call sent = API.calls("sendMessage").get(0);
        assertThat(sent.token()).isEqualTo(MAIN_TOKEN);
        assertThat(sent.text()).isEqualTo("{\"chat_id\":-1001,\"text\":\"Plain\"}");
        assertThat(historic(instance, "ok")).isEqualTo(true);
    }

    @Test
    void aNamedBotUsesItsOwnTokenAndAPhotoByUrlReturnsTheLargestFileId() {
        ProcessInstance instance = start("telegram-photo", Map.of());

        FakeBotApi.Call sent = API.calls("sendPhoto").get(0);
        assertThat(sent.token()).isEqualTo(OTHER_TOKEN);
        assertThat(sent.text())
                .isEqualTo("{\"chat_id\":\"@ops_channel\",\"photo\":\"https://ops.example/chart.png\","
                        + "\"caption\":\"Daily chart\"}");
        assertThat(historic(instance, "photoFileId")).isEqualTo("AgAClarge");
        assertThat(historic(instance, "photoMessageId")).isEqualTo(101L);
    }

    @Test
    void anUnknownBotIsAnErrorListingTheConfiguredOnes() {
        assertThatThrownBy(() -> start("telegram-call", call("cfg", "nobody", "method", "sendMessage", "text", "x")))
                .isInstanceOf(TelegramException.class)
                .hasMessage("Unknown Telegram bot configuration 'nobody'; configured: [main, other]");
        assertThat(API.calls()).isEmpty();
    }

    @Test
    void editDeleteAndAnswerReturnOnlyOk() {
        start("telegram-call", call("method", "editMessageText", "messageId", 55, "text", "Approved by alice"));
        start("telegram-call", call("method", "deleteMessage", "messageId", 55));
        ProcessInstance answered = start(
                "telegram-call", call("method", "answerCallbackQuery", "callbackQueryId", "cb-9", "text", "Done"));

        assertThat(API.calls("editMessageText").get(0).text())
                .isEqualTo("{\"chat_id\":-1001,\"message_id\":55,\"text\":\"Approved by alice\"}");
        assertThat(API.calls("deleteMessage").get(0).text()).isEqualTo("{\"chat_id\":-1001,\"message_id\":55}");
        assertThat(API.calls("answerCallbackQuery").get(0).text())
                .isEqualTo("{\"callback_query_id\":\"cb-9\",\"text\":\"Done\"}");
        assertThat(historic(answered, "ok")).isEqualTo(true);
    }

    @Test
    void aByteArrayVariableIsUploadedAsMultipart() {
        ProcessInstance instance = start(
                "telegram-call",
                call(
                        "method", "sendDocument",
                        "document", Variables.byteArrayValue("%PDF-1.7 report".getBytes(StandardCharsets.UTF_8)),
                        "fileName", "report.pdf",
                        "caption", "Q3"));

        FakeBotApi.Call sent = API.calls("sendDocument").get(0);
        assertThat(sent.contentType()).startsWith("multipart/form-data; boundary=");
        assertThat(sent.text())
                .contains("name=\"chat_id\"\r\n\r\n-1001\r\n")
                .contains("name=\"caption\"\r\n\r\nQ3\r\n")
                .contains("name=\"document\"; filename=\"report.pdf\"\r\nContent-Type: application/octet-stream"
                        + "\r\n\r\n%PDF-1.7 report\r\n");
        assertThat(historic(instance, "ok")).isEqualTo(true);
    }

    @Test
    void theDelegateWritesPrefixedResultVariablesAndUploadsAFileVariableWithItsName() {
        Map<String, Object> variables = new HashMap<>();
        variables.put("orderId", "4711");
        variables.put(
                "report",
                Variables.fileValue("order-4711.pdf")
                        .file("PDFBYTES".getBytes(StandardCharsets.UTF_8))
                        .mimeType("application/pdf")
                        .create());

        ProcessInstance instance = start("telegram-delegate", variables);

        FakeBotApi.Call sent = API.calls("sendDocument").get(0);
        assertThat(sent.text())
                .contains("name=\"caption\"\r\n\r\nReport for 4711\r\n")
                .contains("name=\"document\"; filename=\"order-4711.pdf\"\r\nContent-Type: application/pdf"
                        + "\r\n\r\nPDFBYTES\r\n");
        assertThat(historic(instance, "tgOk")).isEqualTo(true);
        assertThat(historic(instance, "tgMessageId")).isEqualTo(101L);
        assertThat(historic(instance, "tgChatId")).isEqualTo(42L);
        assertThat(historic(instance, "tgDate")).isEqualTo(1700000000L);
        assertThat(historic(instance, "tgFileId")).isEqualTo("BQACdoc");
    }

    @Test
    void aSelectedFailureLeavesThroughABoundaryErrorEvent() {
        API.script(
                "sendMessage",
                403,
                "{\"ok\":false,\"error_code\":403,\"description\":\"Forbidden: bot was blocked by the user\"}");

        ProcessInstance instance = start("telegram-forbidden", Map.of());

        List<String> ended = engine
                .getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .orderByActivityId()
                .asc()
                .list()
                .stream()
                .map(HistoricActivityInstance::getActivityId)
                .toList();
        assertThat(ended).contains("fallback").doesNotContain("delivered");
        assertThat(historic(instance, "errorCode")).isEqualTo("TELEGRAM_FORBIDDEN");
        assertThat(historic(instance, "errorMessage"))
                .isEqualTo("Telegram bot 'main': sendMessage failed with HTTP 403:"
                        + " Forbidden: bot was blocked by the user");
    }

    @Test
    void aFailureThatIsNotSelectedStaysAnExceptionForTheEngine() {
        API.script(
                "sendMessage",
                400,
                "{\"ok\":false,\"error_code\":400,\"description\":\"Bad Request: chat not found\"}");

        assertThatThrownBy(() ->
                        start("telegram-call", call("method", "sendMessage", "text", "x", "bpmnErrorOn", "FORBIDDEN")))
                .isInstanceOfSatisfying(TelegramApiException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(400);
                    assertThat(e.getMessage()).doesNotContain(MAIN_TOKEN);
                });
    }

    @Test
    void anUnknownParameterIsRefusedBeforeAnyCall() {
        assertThatThrownBy(() -> start("telegram-call", call("method", "deleteMessage", "messageId", 1, "text", "x")))
                .hasMessage("Parameter 'text' does not apply to deleteMessage");
        assertThat(API.calls()).isEmpty();
    }
}
