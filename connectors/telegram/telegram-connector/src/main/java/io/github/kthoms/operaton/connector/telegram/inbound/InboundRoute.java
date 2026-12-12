/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import io.github.kthoms.operaton.connector.telegram.TelegramException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Says which updates of a bot start a process or correlate a message, and what is passed on. A plain bean so that it
 * binds from Spring Boot properties and from a plain engine configuration; {@link #validate(String)} checks it when
 * the plugin starts, so a mistake stops the engine instead of surfacing with the first update.
 *
 * <p>The first route of a bot (in configuration order) whose {@code updateType} and pattern match the update and whose
 * sender is allowed handles it. Exactly one of {@code startProcess}, {@code startMessage} and {@code correlateMessage}
 * names the target.
 */
public class InboundRoute {

    private static final Pattern GROUP_NAMES = Pattern.compile("\\(\\?<([A-Za-z][A-Za-z0-9]*)>");

    private String id;
    private String bot;
    private UpdateType updateType;
    private String textPattern;
    private String dataPattern;
    private List<Long> allowedChatIds = new ArrayList<>();
    private List<Long> allowedUserIds = new ArrayList<>();
    private boolean allowAnySender;
    private String startProcess;
    private String startMessage;
    private String correlateMessage;
    private String tenantId;
    private String businessKey;
    private Map<String, String> correlationKeys = new LinkedHashMap<>();
    private Map<String, String> variables = new LinkedHashMap<>();
    private boolean answerCallback = true;
    private String answerText;
    private String unmatchedAnswerText;

    public String getId() {
        return id;
    }

    /** The route's name, unique; used in logs. Required. */
    public void setId(String id) {
        this.id = id;
    }

    public String getBot() {
        return bot;
    }

    /** The bot whose updates the route handles; optional when the bots have a default or there is only one. */
    public void setBot(String bot) {
        this.bot = bot;
    }

    public UpdateType getUpdateType() {
        return updateType;
    }

    /** The kind of update: {@code message}, {@code edited-message}, {@code channel-post} or {@code callback-query}. */
    public void setUpdateType(UpdateType updateType) {
        this.updateType = updateType;
    }

    public String getTextPattern() {
        return textPattern;
    }

    /**
     * A regular expression the whole message text (or caption) must match, for message updates; named groups
     * {@code (?<name>...)} are available as {@code group:<name>}. Without it every message matches.
     */
    public void setTextPattern(String textPattern) {
        this.textPattern = textPattern;
    }

    public String getDataPattern() {
        return dataPattern;
    }

    /** Like {@code text-pattern}, for the callback data of {@code callback-query} updates. */
    public void setDataPattern(String dataPattern) {
        this.dataPattern = dataPattern;
    }

    public List<Long> getAllowedChatIds() {
        return allowedChatIds;
    }

    /** The chats whose updates the route accepts. */
    public void setAllowedChatIds(List<Long> allowedChatIds) {
        this.allowedChatIds = allowedChatIds;
    }

    public List<Long> getAllowedUserIds() {
        return allowedUserIds;
    }

    /** The users whose updates the route accepts. When both lists are set, both must match. */
    public void setAllowedUserIds(List<Long> allowedUserIds) {
        this.allowedUserIds = allowedUserIds;
    }

    public boolean isAllowAnySender() {
        return allowAnySender;
    }

    /**
     * Accepts updates of every chat and user. Anyone who finds the bot can write to it, so a route needs either an
     * allow list or this explicit opt-in.
     */
    public void setAllowAnySender(boolean allowAnySender) {
        this.allowAnySender = allowAnySender;
    }

    public String getStartProcess() {
        return startProcess;
    }

    /** The key of the process definition to start. */
    public void setStartProcess(String startProcess) {
        this.startProcess = startProcess;
    }

    public String getStartMessage() {
        return startMessage;
    }

    /** The name of a message start event: starts the process that has it. */
    public void setStartMessage(String startMessage) {
        this.startMessage = startMessage;
    }

    public String getCorrelateMessage() {
        return correlateMessage;
    }

    /** The name of the message a waiting process instance catches; needs {@code business-key} or {@code correlation-keys}. */
    public void setCorrelateMessage(String correlateMessage) {
        this.correlateMessage = correlateMessage;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getBusinessKey() {
        return businessKey;
    }

    /** A value reference for the business key (to start with, or to find the waiting instance by). */
    public void setBusinessKey(String businessKey) {
        this.businessKey = businessKey;
    }

    public Map<String, String> getCorrelationKeys() {
        return correlationKeys;
    }

    /** Process variable name to value reference: the waiting instance must have these variable values. */
    public void setCorrelationKeys(Map<String, String> correlationKeys) {
        this.correlationKeys = correlationKeys;
    }

    public Map<String, String> getVariables() {
        return variables;
    }

    /** Process variable name to value reference: the variables the started or correlated instance receives. */
    public void setVariables(Map<String, String> variables) {
        this.variables = variables;
    }

    public boolean isAnswerCallback() {
        return answerCallback;
    }

    /** Whether a handled button press is answered with {@code answerCallbackQuery} (stops the spinner). Default true. */
    public void setAnswerCallback(boolean answerCallback) {
        this.answerCallback = answerCallback;
    }

    public String getAnswerText() {
        return answerText;
    }

    /** The notification shown to the user when the press was handled (up to 200 characters). Optional. */
    public void setAnswerText(String answerText) {
        this.answerText = answerText;
    }

    public String getUnmatchedAnswerText() {
        return unmatchedAnswerText;
    }

    /** The alert shown when no waiting instance matches (a button that is no longer valid). Optional. */
    public void setUnmatchedAnswerText(String unmatchedAnswerText) {
        this.unmatchedAnswerText = unmatchedAnswerText;
    }

    /**
     * Checks the route.
     *
     * @param resolvedBot the name of the bot the route belongs to
     * @return the route in the form the dispatcher uses
     * @throws TelegramException for anything that could not work
     */
    CompiledRoute validate(String resolvedBot) {
        String where = "Telegram route '" + id + "': ";
        if (id == null || id.isBlank()) {
            throw new TelegramException("A Telegram route needs an id");
        }
        if (updateType == null) {
            throw new TelegramException(
                    where + "update-type is required (message, edited-message, channel-post or callback-query)");
        }
        int targets = (isSet(startProcess) ? 1 : 0) + (isSet(startMessage) ? 1 : 0) + (isSet(correlateMessage) ? 1 : 0);
        if (targets != 1) {
            throw new TelegramException(
                    where + "set exactly one of start-process, start-message and correlate-message");
        }
        boolean hasPatternFor = updateType.isTextual() ? isSet(textPattern) : isSet(dataPattern);
        if (updateType.isTextual() && isSet(dataPattern)) {
            throw new TelegramException(where + "data-pattern only applies to callback-query routes");
        }
        if (!updateType.isTextual() && isSet(textPattern)) {
            throw new TelegramException(where + "text-pattern only applies to message routes");
        }
        Pattern pattern = null;
        Set<String> groups = new LinkedHashSet<>();
        if (hasPatternFor) {
            String source = updateType.isTextual() ? textPattern : dataPattern;
            try {
                pattern = Pattern.compile(source);
            } catch (PatternSyntaxException e) {
                throw new TelegramException(
                        where + "the pattern is not a valid regular expression: " + e.getDescription(), e);
            }
            Matcher names = GROUP_NAMES.matcher(source);
            while (names.find()) {
                groups.add(names.group(1));
            }
        }
        boolean hasAllowList = !allowedChatIds.isEmpty() || !allowedUserIds.isEmpty();
        if (!hasAllowList && !allowAnySender) {
            throw new TelegramException(
                    where
                            + "set allowed-chat-ids or allowed-user-ids, or allow-any-sender=true: anyone who finds the bot can write to it");
        }
        if (hasAllowList && allowAnySender) {
            throw new TelegramException(where + "allow-any-sender=true contradicts an allow list; set only one");
        }
        if (!updateType.equals(UpdateType.CALLBACK_QUERY)
                && (isSet(answerText) || isSet(unmatchedAnswerText) || !answerCallback)) {
            throw new TelegramException(where
                    + "answer-callback, answer-text and unmatched-answer-text only apply to callback-query routes");
        }
        if (isSet(unmatchedAnswerText) && !isSet(correlateMessage)) {
            throw new TelegramException(where + "unmatched-answer-text only applies to correlate-message routes");
        }
        if ((isSet(answerText) && answerText.length() > 200)
                || (isSet(unmatchedAnswerText) && unmatchedAnswerText.length() > 200)) {
            throw new TelegramException(
                    where + "answer-text and unmatched-answer-text are at most 200 characters (Telegram's limit)");
        }
        if (!answerCallback && (isSet(answerText) || isSet(unmatchedAnswerText))) {
            throw new TelegramException(where + "answer-text and unmatched-answer-text need answer-callback=true");
        }
        if (isSet(correlateMessage) && !isSet(businessKey) && correlationKeys.isEmpty()) {
            throw new TelegramException(
                    where + "correlate-message needs a business-key or correlation-keys to find the waiting instance");
        }
        if (!isSet(correlateMessage) && !correlationKeys.isEmpty()) {
            throw new TelegramException(where + "correlation-keys only apply to correlate-message routes");
        }
        if (isSet(startMessage) && isSet(businessKey)) {
            throw new TelegramException(
                    where + "a message start cannot set a business key; use start-process or variables");
        }
        try {
            ValueRef business = isSet(businessKey) ? ValueRef.parse(businessKey, updateType, groups) : null;
            Map<String, ValueRef> keys = refs(correlationKeys, groups, where);
            Map<String, ValueRef> vars = refs(variables, groups, where);
            String target = isSet(startProcess) ? startProcess : isSet(startMessage) ? startMessage : correlateMessage;
            CompiledRoute.Target kind = isSet(startProcess)
                    ? CompiledRoute.Target.START_PROCESS
                    : isSet(startMessage) ? CompiledRoute.Target.START_MESSAGE : CompiledRoute.Target.CORRELATE;
            return new CompiledRoute(
                    id,
                    resolvedBot,
                    updateType,
                    pattern,
                    Set.copyOf(allowedChatIds),
                    Set.copyOf(allowedUserIds),
                    allowAnySender,
                    kind,
                    target,
                    isSet(tenantId) ? tenantId : null,
                    business,
                    keys,
                    vars,
                    answerCallback,
                    isSet(answerText) ? answerText : null,
                    isSet(unmatchedAnswerText) ? unmatchedAnswerText : null);
        } catch (TelegramException e) {
            throw new TelegramException(where + e.getMessage(), e);
        }
    }

    private Map<String, ValueRef> refs(Map<String, String> source, Set<String> groups, String where) {
        Map<String, ValueRef> refs = new LinkedHashMap<>();
        source.forEach((name, ref) -> {
            if (name == null || name.isBlank()) {
                throw new TelegramException("a process variable name is blank");
            }
            refs.put(name, ValueRef.parse(ref, updateType, groups));
        });
        return refs;
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }
}
