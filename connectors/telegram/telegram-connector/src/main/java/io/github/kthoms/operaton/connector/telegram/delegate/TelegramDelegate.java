/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.delegate;

import io.github.kthoms.operaton.connector.telegram.TelegramActions;
import io.github.kthoms.operaton.connector.telegram.TelegramBotRegistry;
import io.github.kthoms.operaton.connector.telegram.TelegramCall;
import io.github.kthoms.operaton.connector.telegram.TelegramException;
import io.github.kthoms.operaton.connector.telegram.TelegramOperation;
import io.github.kthoms.operaton.connector.telegram.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link JavaDelegate} alternative to the {@code telegram} connector. It takes the same parameters, read from the
 * service task's <em>input parameters</em> ({@code operaton:inputOutput}), and writes the results as process variables
 * named {@code <resultPrefix><Name>} (default prefix {@code telegram}): {@code telegramOk}, {@code telegramMessageId},
 * {@code telegramChatId}, {@code telegramDate}, {@code telegramFileId}.
 *
 * <p>A file to send is a process variable named by the delegate-only parameter {@code documentVariable} or {@code
 * photoVariable}: a file variable keeps its file name and content type, a byte array needs {@code fileName}. Stateless and
 * therefore safe as a singleton bean or when instantiated per class name. The no-argument constructor finds the bots
 * through the engine that runs the task.
 *
 * <p>Every text result passes through {@link LongText}: one longer than the {@code string-variable-limit} is stored as
 * a JSON object value (needs Spin JSON), see the README.
 */
public class TelegramDelegate implements JavaDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(TelegramDelegate.class);

    private static final int MAX_LOGGED_ID_LENGTH = 200;

    /** Local variable names that are never read as input, in lower case: credentials and endpoints are configuration. */
    private static final Set<String> REFUSED_NAMES =
            Set.of("token", "password", "secret", "url", "baseurl", "webhooksecrettoken", "webhookurl");

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /** The delegate-only parameter naming the process variable (a file or bytes) to send as {@code document}. */
    public static final String DOCUMENT_VARIABLE = "documentVariable";

    /** The delegate-only parameter naming the process variable (a file or bytes) to send as {@code photo}. */
    public static final String PHOTO_VARIABLE = "photoVariable";

    /**
     * The longest file id assumed: the Bot API documents a {@code file_id} only as an identifier that can be used to
     * download or reuse the file and states no maximum (<a href="https://core.telegram.org/bots/api#file">Bot API,
     * File</a>), so 512 characters is an assumption, not a documented limit.
     */
    private static final int FILE_ID_LENGTH = 512;

    private final TelegramBotRegistry registry;

    /** Finds the bots through the engine that runs the task. */
    public TelegramDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public TelegramDelegate(TelegramBotRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        for (String local : execution.getVariablesLocal().keySet()) {
            if (REFUSED_NAMES.contains(local.toLowerCase(Locale.ROOT))) {
                throw new TelegramException(
                        "telegram" + ": the local variable '" + local
                                + "' is refused as input: credentials and endpoints are set in the configuration, never per call");
            }
        }
        Map<String, Object> parameters = new HashMap<>();
        VariableMap local = execution.getVariablesLocalTyped();
        for (String name : local.keySet()) {
            TypedValue typed = local.getValueTyped(name);
            parameters.put(name, typed instanceof FileValue ? typed : typed.getValue());
        }
        fromVariable(execution, parameters, DOCUMENT_VARIABLE, "document");
        fromVariable(execution, parameters, PHOTO_VARIABLE, "photo");
        TelegramBotRegistry bots = registry != null ? registry : TelegramBotRegistry.current();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = bots.stringVariableLimit();
        String[] operation = {"telegram"};
        Map<String, Object> result = TelegramActions.execute(
                bots, parameters, false, Set.of(RESULT_PREFIX, DOCUMENT_VARIABLE, PHOTO_VARIABLE), call -> {
                    operation[0] = call.operation().method();
                    refuseUnstorableFileId(call, limit, configuration);
                });

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "telegram"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            String name = prefix
                    + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                    + entry.getKey().substring(1);
            Object value;
            try {
                value = LongText.value(entry.getValue(), limit, configuration);
            } catch (LongText.MissingSerializerException e) {
                // ERR-9: Telegram confirmed the send, a failure now would make the job retry send the file again, so
                // this one variable stays unset (the other results are still set)
                LOG.warn(
                        "Telegram '{}' to chat {} succeeded (message id {}) but the result variable '{}' cannot be"
                                + " stored: {} Leaving it unset.",
                        operation[0],
                        sanitise(result.get("chatId")),
                        sanitise(result.get("messageId")),
                        name,
                        e.getMessage());
                continue;
            }
            execution.setVariable(name, value);
        }
    }

    /** An external id for a log line: control characters replaced, cut to {@value #MAX_LOGGED_ID_LENGTH} characters. */
    private static String sanitise(Object id) {
        if (id == null) {
            return "";
        }
        String clean = id.toString().replaceAll("\\p{Cntrl}", "_");
        return clean.length() <= MAX_LOGGED_ID_LENGTH ? clean : clean.substring(0, MAX_LOGGED_ID_LENGTH);
    }

    /**
     * A document or photo is sent, and Telegram answers with its file id, text that Telegram documents without a
     * maximum (assumed to fit {@value #FILE_ID_LENGTH} characters). A send that changes something must not fail while
     * storing its result: the job would run again and send the file a second time. So when the id could exceed the
     * limit and the engine cannot store a JSON object value, the send is refused before the request.
     */
    private static void refuseUnstorableFileId(
            TelegramCall call, int limit, ProcessEngineConfigurationImpl configuration) {
        if ((call.operation() == TelegramOperation.SEND_DOCUMENT || call.operation() == TelegramOperation.SEND_PHOTO)
                && FILE_ID_LENGTH > limit) {
            LongText.requireStorable(
                    configuration,
                    call.operation().method(),
                    "the result may hold a file id of " + FILE_ID_LENGTH
                            + " characters and the string-variable-limit is only " + limit,
                    FILE_ID_LENGTH);
        }
    }

    /** Takes the file or bytes from the process variable that {@code parameter} names and passes it as {@code target}. */
    private static void fromVariable(
            DelegateExecution execution, Map<String, Object> parameters, String parameter, String target) {
        Object named = parameters.get(parameter);
        if (named == null || named.toString().isBlank()) {
            return;
        }
        String name = named.toString().trim();
        TypedValue typed = execution.getVariableTyped(name, false);
        if (typed == null || typed.getValue() == null) {
            throw new TelegramException("The process variable '" + name + "' named by " + parameter + " is not set");
        }
        parameters.put(target, typed instanceof FileValue ? typed : typed.getValue());
    }
}
