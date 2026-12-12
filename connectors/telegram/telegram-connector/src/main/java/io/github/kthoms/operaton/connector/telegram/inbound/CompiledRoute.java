/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A validated {@link InboundRoute}: immutable and safe to share between threads (a {@link Matcher} is created per update). */
record CompiledRoute(
        String id,
        String bot,
        UpdateType type,
        Pattern pattern,
        Set<Long> allowedChatIds,
        Set<Long> allowedUserIds,
        boolean anySender,
        Target target,
        String targetName,
        String tenantId,
        ValueRef businessKey,
        Map<String, ValueRef> correlationKeys,
        Map<String, ValueRef> variables,
        boolean answerCallback,
        String answerText,
        String unmatchedAnswerText) {

    enum Target {
        START_PROCESS,
        START_MESSAGE,
        CORRELATE
    }

    /** The outcome of matching: whether the route applies by kind and pattern, and the matcher for the group values. */
    record Match(boolean matched, Matcher matcher) {
        static final Match NO = new Match(false, null);
    }

    /** Whether the route's update type and pattern fit; the sender is checked separately. */
    Match match(TelegramUpdate update) {
        if (update.type() != type) {
            return Match.NO;
        }
        if (pattern == null) {
            return new Match(true, null);
        }
        String subject = type.isTextual() ? update.text() : update.data();
        if (subject == null) {
            return Match.NO;
        }
        Matcher matcher = pattern.matcher(subject);
        return matcher.matches() ? new Match(true, matcher) : Match.NO;
    }

    /** Whether the update's chat and user are allowed (every configured list must contain its value). */
    boolean senderAllowed(TelegramUpdate update) {
        if (anySender) {
            return true;
        }
        if (!allowedChatIds.isEmpty() && (update.chatId() == null || !allowedChatIds.contains(update.chatId()))) {
            return false;
        }
        return allowedUserIds.isEmpty() || (update.userId() != null && allowedUserIds.contains(update.userId()));
    }
}
