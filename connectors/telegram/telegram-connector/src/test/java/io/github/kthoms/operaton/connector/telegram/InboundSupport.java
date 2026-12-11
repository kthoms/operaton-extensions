/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.kthoms.operaton.connector.telegram.inbound.InboundRoute;
import io.github.kthoms.operaton.connector.telegram.inbound.UpdateType;
import io.github.kthoms.operaton.connector.telegram.internal.Json;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;

/** Builders for updates and routes, and a log capture, shared by the inbound tests. */
final class InboundSupport {

    static final String DEPLOYED =
            "bpmn/order-approval.bpmn bpmn/support-ticket.bpmn bpmn/feedback.bpmn bpmn/late-start.bpmn bpmn/flaky-start.bpmn";

    private InboundSupport() {}

    /** A message update; {@code username} may be {@code null} (a user without one). */
    static String message(long updateId, long chatId, long userId, String username, String text) {
        Map<String, Object> from = new LinkedHashMap<>();
        from.put("id", userId);
        from.put("first_name", "Alice");
        if (username != null) {
            from.put("username", username);
        }
        Map<String, Object> chat = new LinkedHashMap<>();
        chat.put("id", chatId);
        chat.put("type", "private");
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("message_id", 9L);
        message.put("from", from);
        message.put("chat", chat);
        message.put("date", 1700000000L);
        message.put("text", text);
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("update_id", updateId);
        update.put("message", message);
        return Json.write(update);
    }

    /** A button press on a message the bot sent. */
    static String callback(long updateId, String callbackId, long userId, String username, String data) {
        Map<String, Object> from = new LinkedHashMap<>();
        from.put("id", userId);
        from.put("first_name", "Alice");
        from.put("username", username);
        Map<String, Object> chat = new LinkedHashMap<>();
        chat.put("id", 42L);
        chat.put("type", "private");
        Map<String, Object> sent = new LinkedHashMap<>();
        sent.put("message_id", 101L);
        sent.put("chat", chat);
        Map<String, Object> callback = new LinkedHashMap<>();
        callback.put("id", callbackId);
        callback.put("from", from);
        callback.put("message", sent);
        callback.put("data", data);
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("update_id", updateId);
        update.put("callback_query", callback);
        return Json.write(update);
    }

    /** The routes of the scenario: a ticket command, the approval buttons, free feedback and a broken target. */
    static List<InboundRoute> routes() {
        InboundRoute ticket = route("ticket", UpdateType.MESSAGE);
        ticket.setTextPattern("(?s)/ticket(?:@\\w+)?\\s+(?<subject>.+)");
        ticket.setAllowedChatIds(List.of(42L));
        ticket.setStartProcess("support-ticket");
        ticket.setBusinessKey("updateId");
        ticket.setVariables(
                map("subject", "group:subject", "requester", "userId", "chatId", "chatId", "username", "username"));

        InboundRoute decision = route("decision", UpdateType.CALLBACK_QUERY);
        decision.setDataPattern("(?<action>approve|reject):(?<order>[A-Za-z0-9-]+)");
        decision.setAllowedUserIds(List.of(7L, 8L));
        decision.setCorrelateMessage("approval-decision");
        decision.setCorrelationKeys(map("orderId", "group:order"));
        decision.setVariables(map("decision", "group:action", "approver", "username"));
        decision.setAnswerText("Recorded");
        decision.setUnmatchedAnswerText("This request is no longer open");

        InboundRoute feedback = route("feedback", UpdateType.MESSAGE);
        feedback.setTextPattern("(?s)feedback: (?<text>.*)");
        feedback.setAllowAnySender(true);
        feedback.setStartMessage("telegram-feedback");
        feedback.setVariables(map("feedback", "group:text"));

        InboundRoute broken = route("broken", UpdateType.MESSAGE);
        broken.setTextPattern("/broken");
        broken.setAllowedChatIds(List.of(42L));
        broken.setStartProcess("does-not-exist");

        InboundRoute flaky = route("flaky", UpdateType.MESSAGE);
        flaky.setTextPattern("/flaky");
        flaky.setAllowedChatIds(List.of(42L));
        flaky.setStartProcess("flaky-start");
        return List.of(ticket, decision, feedback, broken, flaky);
    }

    static InboundRoute route(String id, UpdateType type) {
        InboundRoute route = new InboundRoute();
        route.setId(id);
        route.setUpdateType(type);
        return route;
    }

    static Map<String, String> map(String... keyValues) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put(keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    /** Captures what the connector logs. */
    static ListAppender<ILoggingEvent> capture() {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger().addAppender(appender);
        return appender;
    }

    static void release(ListAppender<ILoggingEvent> appender) {
        logger().detachAppender(appender);
        appender.stop();
    }

    private static Logger logger() {
        Logger logger = (Logger) LoggerFactory.getLogger("io.github.kthoms.operaton.connector.telegram");
        logger.setLevel(Level.INFO);
        return logger;
    }

    static boolean logged(ListAppender<ILoggingEvent> appender, Level level, String fragment) {
        return appender.list.stream()
                .anyMatch(e -> e.getLevel() == level && e.getFormattedMessage().contains(fragment));
    }
}
