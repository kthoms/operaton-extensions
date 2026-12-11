/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.telegram.internal.Json;
import java.io.ByteArrayInputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Parameter validation and the exact Bot API fields that result, without any HTTP. */
class TelegramParamsTest {

    private static TelegramBotRegistry registry(String chat, String parseMode, long maxUpload) {
        TelegramBotConfig bot = new TelegramBotConfig();
        bot.setToken("123456:secret-token");
        bot.setDefaultChatId(chat);
        bot.setDefaultParseMode(parseMode);
        bot.setMaxUploadBytes(maxUpload);
        return new TelegramBotRegistry(Map.of("main", bot), null, 2000);
    }

    private static final TelegramBotRegistry BOTS = registry("-1001", null, 1024);

    private static Map<String, Object> params(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static TelegramCall parse(Object... keyValues) {
        return TelegramParams.parse(params(keyValues), true, Set.of(), BOTS);
    }

    @Test
    void sendMessageBuildsTheBotApiFieldsInOrder() {
        TelegramCall call = parse(
                "method", "sendMessage",
                "chatId", "42",
                "text", "Order 4711 <b>overdue</b>",
                "parseMode", "html",
                "messageThreadId", 7,
                "disableNotification", true,
                "replyToMessageId", "99",
                "disableLinkPreview", true);

        assertThat(call.operation()).isEqualTo(TelegramOperation.SEND_MESSAGE);
        assertThat(Json.write(call.fields()))
                .isEqualTo("{\"chat_id\":42,\"message_thread_id\":7,\"disable_notification\":true,"
                        + "\"reply_parameters\":{\"message_id\":99},\"text\":\"Order 4711 <b>overdue</b>\","
                        + "\"parse_mode\":\"HTML\",\"link_preview_options\":{\"is_disabled\":true}}");
    }

    @Test
    void theBotsDefaultChatAndParseModeApplyWhenTheCallNamesNone() {
        TelegramBotRegistry bots = registry("@ops_channel", "MarkdownV2", 1024);

        TelegramCall call = TelegramParams.parse(params("method", "sendMessage", "text", "hi"), true, Set.of(), bots);

        assertThat(Json.write(call.fields()))
                .isEqualTo("{\"chat_id\":\"@ops_channel\",\"text\":\"hi\",\"parse_mode\":\"MarkdownV2\"}");
    }

    @Test
    void aMissingChatWithoutDefaultFailsNamingTheParameter() {
        TelegramBotRegistry bots = registry(null, null, 1024);

        assertThatThrownBy(
                        () -> TelegramParams.parse(params("method", "sendMessage", "text", "hi"), true, Set.of(), bots))
                .isInstanceOf(TelegramException.class)
                .hasMessageContaining("'chatId' is required")
                .hasMessageContaining("default-chat-id");
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "12.5", "@a", "-", "@bad name"})
    void invalidChatIdsAreRefused(String chatId) {
        assertThatThrownBy(() -> parse("method", "sendMessage", "text", "x", "chatId", chatId))
                .isInstanceOf(TelegramException.class)
                .hasMessageContaining("numeric chat id or @channelusername");
    }

    @Test
    void textIsRequiredAndNotBlank() {
        assertThatThrownBy(() -> parse("method", "sendMessage", "text", "  "))
                .hasMessageContaining("'text' is required");
        assertThatThrownBy(() -> parse("method", "sendMessage")).hasMessageContaining("'text' is required");
    }

    @Test
    void methodIsRequiredAndKnown() {
        assertThatThrownBy(() -> parse("text", "x")).hasMessageContaining("'method' is required");
        assertThatThrownBy(() -> parse("method", "sendVideo"))
                .hasMessageContaining("Unknown Telegram method 'sendVideo'")
                .hasMessageContaining("sendMessage")
                .hasMessageContaining("answerCallbackQuery");
    }

    @Test
    void methodNamesAreCaseInsensitive() {
        assertThat(parse("method", "SENDMESSAGE", "text", "x").operation()).isEqualTo(TelegramOperation.SEND_MESSAGE);
    }

    @Test
    void strictModeRefusesUnknownAndInapplicableParameters() {
        assertThatThrownBy(() -> parse("method", "sendMessage", "text", "x", "txt", "typo"))
                .hasMessage("Unknown parameter 'txt' for sendMessage");
        assertThatThrownBy(() -> parse("method", "deleteMessage", "messageId", 1, "text", "x"))
                .hasMessage("Parameter 'text' does not apply to deleteMessage");
    }

    @Test
    void lenientModeIgnoresOtherVariablesAndAcceptsDelegateParameters() {
        TelegramCall call = TelegramParams.parse(
                params("method", "sendMessage", "text", "x", "orderId", 4711, "resultPrefix", "tg", "photo", "ignored"),
                false,
                Set.of("resultPrefix"),
                BOTS);

        assertThat(Json.write(call.fields())).isEqualTo("{\"chat_id\":-1001,\"text\":\"x\"}");
    }

    @Test
    void nullValuesCountAsAbsent() {
        TelegramCall call = parse("method", "sendMessage", "text", "x", "parseMode", null, "inlineKeyboard", null);

        assertThat(Json.write(call.fields())).isEqualTo("{\"chat_id\":-1001,\"text\":\"x\"}");
    }

    @Test
    void anUnknownParseModeIsRefused() {
        assertThatThrownBy(() -> parse("method", "sendMessage", "text", "x", "parseMode", "bold"))
                .hasMessageContaining("Invalid parse mode 'bold'");
    }

    @Test
    void anInlineKeyboardOfRowsBuildsInlineKeyboardMarkup() {
        TelegramCall call = parse(
                "method",
                "sendMessage",
                "text",
                "Approve?",
                "inlineKeyboard",
                List.of(
                        List.of(
                                Map.of("text", "Approve", "callbackData", "approve:4711"),
                                Map.of("text", "Reject", "callbackData", "reject:4711")),
                        List.of(Map.of("text", "Open", "url", "https://ops.example/4711"))));

        assertThat(Json.write(call.fields().get("reply_markup")))
                .isEqualTo("{\"inline_keyboard\":[[{\"text\":\"Approve\",\"callback_data\":\"approve:4711\"},"
                        + "{\"text\":\"Reject\",\"callback_data\":\"reject:4711\"}],"
                        + "[{\"text\":\"Open\",\"url\":\"https://ops.example/4711\"}]]}");
    }

    @Test
    void aListOfButtonsIsOneRowAndATextIsParsedAsJson() {
        Object oneRow = TelegramParams.inlineKeyboard(List.of(Map.of("text", "A", "callbackData", "a")));
        Object fromJson = TelegramParams.inlineKeyboard("[[{\"text\":\"A\",\"callbackData\":\"a\"}]]");

        assertThat(Json.write(oneRow)).isEqualTo("{\"inline_keyboard\":[[{\"text\":\"A\",\"callback_data\":\"a\"}]]}");
        assertThat(Json.write(fromJson)).isEqualTo(Json.write(oneRow));
    }

    @Test
    void invalidKeyboardsAreRefusedWithTheButtonNamed() {
        assertThatThrownBy(() -> TelegramParams.inlineKeyboard(List.of(Map.of("text", "A"))))
                .hasMessageContaining("'A' needs exactly one of callbackData and url");
        assertThatThrownBy(() -> TelegramParams.inlineKeyboard(
                        List.of(Map.of("text", "A", "callbackData", "a", "url", "https://x"))))
                .hasMessageContaining("'A' needs exactly one of callbackData and url");
        assertThatThrownBy(() -> TelegramParams.inlineKeyboard(List.of(Map.of("callbackData", "a"))))
                .hasMessageContaining("needs a text");
        assertThatThrownBy(() -> TelegramParams.inlineKeyboard(List.of(Map.of("text", "A", "callback", "a"))))
                .hasMessageContaining("Unknown button key 'callback'");
        assertThatThrownBy(() -> TelegramParams.inlineKeyboard(List.of(List.of())))
                .hasMessageContaining("has no button");
        assertThatThrownBy(() -> TelegramParams.inlineKeyboard(List.of("x"))).hasMessageContaining("list of rows");
        assertThatThrownBy(() -> TelegramParams.inlineKeyboard(42)).hasMessageContaining("list of button rows");
    }

    @Test
    void callbackDataIsLimitedTo64BytesNotCharacters() {
        String sixtyFourBytes = "a".repeat(64);
        String twoBytePerCharacter = "é".repeat(33); // 66 bytes, 33 characters

        assertThat(TelegramParams.inlineKeyboard(List.of(Map.of("text", "A", "callbackData", sixtyFourBytes))))
                .isNotNull();
        assertThatThrownBy(() -> TelegramParams.inlineKeyboard(
                        List.of(Map.of("text", "A", "callbackData", twoBytePerCharacter))))
                .hasMessageContaining("66 bytes")
                .hasMessageContaining("1 to 64");
        assertThatThrownBy(() ->
                        TelegramParams.inlineKeyboard(List.of(Map.of("text", "A", "callbackData", "a".repeat(65)))))
                .hasMessageContaining("65 bytes");
    }

    @Test
    void editMessageTextNeedsAPositiveMessageId() {
        TelegramCall call = parse("method", "editMessageText", "chatId", 5, "messageId", "12", "text", "Done");

        assertThat(Json.write(call.fields())).isEqualTo("{\"chat_id\":5,\"message_id\":12,\"text\":\"Done\"}");
        assertThatThrownBy(() -> parse("method", "editMessageText", "text", "x"))
                .hasMessageContaining("'messageId' is required");
        assertThatThrownBy(() -> parse("method", "deleteMessage", "messageId", 0))
                .hasMessageContaining("'messageId' must be positive");
        assertThatThrownBy(() -> parse("method", "deleteMessage", "messageId", "abc"))
                .hasMessageContaining("'messageId' must be a whole number");
    }

    @Test
    void answerCallbackQueryDoesNotNeedAChat() {
        TelegramCall call = parse(
                "method", "answerCallbackQuery", "callbackQueryId", "cb-1", "text", "Approved", "showAlert", "true");

        assertThat(Json.write(call.fields()))
                .isEqualTo("{\"callback_query_id\":\"cb-1\",\"text\":\"Approved\",\"show_alert\":true}");
    }

    @Test
    void aStringDocumentIsAFileIdOrUrlAndAnUploadNeedsAFileName() {
        TelegramCall byReference = parse("method", "sendDocument", "document", "BQACfileid", "caption", "Report");
        TelegramCall upload = parse(
                "method",
                "sendDocument",
                "document",
                new byte[] {1, 2, 3},
                "fileName",
                "report.pdf",
                "contentType",
                "application/pdf");

        assertThat(byReference.upload()).isNull();
        assertThat(Json.write(byReference.fields()))
                .isEqualTo("{\"chat_id\":-1001,\"document\":\"BQACfileid\",\"caption\":\"Report\"}");
        assertThat(upload.upload().fileName()).isEqualTo("report.pdf");
        assertThat(upload.upload().contentType()).isEqualTo("application/pdf");
        assertThat(upload.upload().content()).containsExactly(1, 2, 3);
        assertThat(Json.write(upload.fields())).isEqualTo("{\"chat_id\":-1001}");
        assertThatThrownBy(() -> parse("method", "sendDocument", "document", new byte[] {1}))
                .hasMessageContaining("'fileName' is required");
    }

    @Test
    void streamsAreReadUpToTheUploadLimitAndOversizedFilesAreRefused() {
        TelegramCall fromStream =
                parse("method", "sendPhoto", "photo", new ByteArrayInputStream(new byte[100]), "fileName", "p.png");

        assertThat(fromStream.upload().content()).hasSize(100);
        assertThat(fromStream.upload().contentType()).isEqualTo("application/octet-stream");
        assertThatThrownBy(() -> parse("method", "sendPhoto", "photo", new byte[1025], "fileName", "p.png"))
                .hasMessageContaining("1025 bytes")
                .hasMessageContaining("max-upload-bytes 1024");
        assertThatThrownBy(() -> parse(
                        "method", "sendPhoto", "photo", new ByteArrayInputStream(new byte[2000]), "fileName", "p.png"))
                .hasMessageContaining("larger than max-upload-bytes 1024");
        assertThatThrownBy(() -> parse("method", "sendPhoto", "photo", new byte[0], "fileName", "p.png"))
                .hasMessageContaining("is empty");
        assertThatThrownBy(() -> parse("method", "sendPhoto", "photo", 42))
                .hasMessageContaining("must be a file_id or URL");
        assertThatThrownBy(() -> parse("method", "sendPhoto")).hasMessageContaining("'photo' is required");
    }

    @Test
    void bpmnErrorOnAcceptsAListOrACommaSeparatedText() {
        assertThat(parse("method", "deleteMessage", "messageId", 1, "bpmnErrorOn", "forbidden, BAD_REQUEST")
                        .bpmnErrorOn())
                .containsExactlyInAnyOrder(TelegramErrorKind.FORBIDDEN, TelegramErrorKind.BAD_REQUEST);
        assertThat(parse("method", "deleteMessage", "messageId", 1, "bpmnErrorOn", List.of("not-found"))
                        .bpmnErrorOn())
                .containsExactly(TelegramErrorKind.NOT_FOUND);
        assertThatThrownBy(() -> parse("method", "deleteMessage", "messageId", 1, "bpmnErrorOn", "TOO_MANY"))
                .hasMessageContaining("Unknown bpmnErrorOn value 'TOO_MANY'");
    }

    @Test
    void bpmnErrorCodesAreStable() {
        assertThat(TelegramErrorKind.FORBIDDEN.bpmnErrorCode()).isEqualTo("TELEGRAM_FORBIDDEN");
        assertThat(TelegramErrorKind.of(429)).isNull();
        assertThat(TelegramErrorKind.of(404)).isEqualTo(TelegramErrorKind.NOT_FOUND);
    }
}
