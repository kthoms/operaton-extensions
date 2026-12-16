/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * ERR-9: once Telegram has confirmed a send, an answer that cannot be read fully does not fail the call (the job retry
 * would send the message again): a WARN names the call and the variables it would have filled stay unset.
 */
class TelegramConfirmationTest {

    private FakeBotApi api;
    private TelegramBotRegistry registry;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        api = new FakeBotApi();
        TelegramBotConfig bot = Engines.bot(api, "1:token");
        registry = new TelegramBotRegistry(Map.of("main", bot), "main", 2000);
        logs = InboundSupport.capture();
    }

    @AfterEach
    void tearDown() {
        InboundSupport.release(logs);
        registry.close();
        api.close();
    }

    private Map<String, Object> send() {
        return TelegramActions.execute(
                registry, Map.of("method", "sendMessage", "chatId", 42, "text", "hi"), true, Set.of());
    }

    @Test
    void aConfirmationWithoutMessageIdCompletesAndLeavesMessageIdUnset() {
        api.script("sendMessage", 200, "{\"ok\":true,\"result\":{\"chat\":{\"id\":42},\"date\":1700000000}}");

        Map<String, Object> out = send();

        assertThat(api.calls("sendMessage")).hasSize(1);
        assertThat(out).containsEntry("ok", true).containsEntry("chatId", 42L).containsEntry("date", 1700000000L);
        assertThat(out).doesNotContainKey("messageId");
        assertThat(InboundSupport.logged(logs, Level.WARN, "answer has no numeric message_id"))
                .isTrue();
    }

    @Test
    void aConfirmationWithANonNumericMessageIdLeavesItUnset() {
        api.script("sendMessage", 200, "{\"ok\":true,\"result\":{\"message_id\":\"x\",\"chat\":{\"id\":42}}}");

        Map<String, Object> out = send();

        assertThat(out).containsEntry("ok", true).doesNotContainKey("messageId");
        assertThat(InboundSupport.logged(logs, Level.WARN, "leaving messageId unset"))
                .isTrue();
    }

    @Test
    void aConfirmationThatIsNotAMessageCompletesWithOkOnly() {
        api.script("sendMessage", 200, "{\"ok\":true,\"result\":\"done\"}");

        Map<String, Object> out = send();

        assertThat(api.calls("sendMessage")).hasSize(1);
        assertThat(out).containsOnlyKeys("ok");
        assertThat(InboundSupport.logged(logs, Level.WARN, "answer is not a message"))
                .isTrue();
    }

    @Test
    void aConfirmationWithoutChatIdAndDateLeavesThemUnsetAndWarnsPerField() {
        api.script("sendMessage", 200, "{\"ok\":true,\"result\":{\"message_id\":7}}");

        Map<String, Object> out = send();

        assertThat(api.calls("sendMessage")).hasSize(1);
        assertThat(out).containsEntry("ok", true).containsEntry("messageId", 7L);
        assertThat(out).doesNotContainKeys("chatId", "date");
        assertThat(InboundSupport.logged(logs, Level.WARN, "no usable 'chat.id'"))
                .isTrue();
        assertThat(InboundSupport.logged(logs, Level.WARN, "no usable 'date'")).isTrue();
        assertThat(InboundSupport.logged(logs, Level.WARN, "leaving chatId unset"))
                .isTrue();
        assertThat(InboundSupport.logged(logs, Level.WARN, "leaving date unset"))
                .isTrue();
    }

    @Test
    void aConfirmationWithAnObjectInChatIdAndDateLeavesThemUnsetWithoutLoggingTheValue() {
        api.script(
                "sendMessage",
                200,
                "{\"ok\":true,\"result\":{\"message_id\":7,\"chat\":{\"id\":{\"secret\":\"CHAT-OBJECT\"}},"
                        + "\"date\":{\"secret\":\"DATE-OBJECT\"}}}");

        Map<String, Object> out = send();

        assertThat(out).containsEntry("ok", true).containsEntry("messageId", 7L);
        assertThat(out).doesNotContainKeys("chatId", "date");
        assertThat(InboundSupport.logged(logs, Level.WARN, "no usable 'chat.id'"))
                .isTrue();
        assertThat(InboundSupport.logged(logs, Level.WARN, "no usable 'date'")).isTrue();
        assertThat(InboundSupport.logged(logs, Level.WARN, "OBJECT"))
                .as("never the value")
                .isFalse();
    }

    @Test
    void aSendDocumentConfirmationWithoutFileIdLeavesItUnsetAndWarns() {
        api.script("sendDocument", 200, "{\"ok\":true,\"result\":{\"message_id\":7,\"chat\":{\"id\":42},\"date\":1}}");

        Map<String, Object> out = TelegramActions.execute(
                registry, Map.of("method", "sendDocument", "chatId", 42, "document", "AgACfile"), true, Set.of());

        assertThat(api.calls("sendDocument")).hasSize(1);
        assertThat(out).containsEntry("ok", true).containsEntry("messageId", 7L).containsEntry("chatId", 42L);
        assertThat(out).doesNotContainKey("fileId");
        assertThat(InboundSupport.logged(logs, Level.WARN, "no usable 'document.file_id'"))
                .isTrue();
    }

    @Test
    void aSendPhotoConfirmationWithAnObjectInsteadOfTheSizesLeavesFileIdUnset() {
        api.script(
                "sendPhoto",
                200,
                "{\"ok\":true,\"result\":{\"message_id\":7,\"chat\":{\"id\":42},\"date\":1,\"photo\":{\"x\":1}}}");

        Map<String, Object> out = TelegramActions.execute(
                registry, Map.of("method", "sendPhoto", "chatId", 42, "photo", "AgACfile"), true, Set.of());

        assertThat(out).containsEntry("ok", true).doesNotContainKey("fileId");
        assertThat(InboundSupport.logged(logs, Level.WARN, "no usable 'photo[].file_id'"))
                .isTrue();
    }
}
