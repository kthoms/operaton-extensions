/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.delegate;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;
import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeRegistry;
import io.github.kthoms.operaton.connector.awseventbridge.internal.LongText;
import io.github.kthoms.operaton.connector.awseventbridge.internal.RedactedCause;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Values;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EntryFailure;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsOutcome;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Puts events on an event bus ({@code eventbridge-put-events}); use as {@code
 * operaton:delegateExpression=""} or {@code operaton:class}. Parameters: {@link
 * PutEventsAction}. For {@code deliveryMode = IMMEDIATE} the variables are {@code <prefix>EventIds} (a JSON array text
 * with one id per event, {@code null} for an event that was not accepted; unset when AWS confirmed the call without
 * listing the ids), {@code <prefix>FailedEntryCount} and, when entries failed with {@code entryFailure = REPORT},
 * {@code <prefix>FailedEntries} (a JSON array text of {@code {"index":n,"errorCode":"..."}}).
 */
public class PutEventsDelegate extends AbstractOutboundDelegate {

    private static final Logger LOG = LoggerFactory.getLogger(PutEventsDelegate.class);
    private static final List<String> PARAMETERS = parameters();

    /**
     * The longest result text: a JSON array of event ids (at most 64 characters each, 10 of them) or of failed entries
     * ({@code {"index":9,"errorCode":"<64 characters>"}}, at most 10).
     */
    private static final int LONGEST_RESULT = 1100;

    /** Finds the settings through the engine that runs the task. */
    public PutEventsDelegate() {
        super(PutEventsAction.ID, PARAMETERS, "eventbridge", null);
    }

    public PutEventsDelegate(AwsEventbridgeRegistry registry) {
        super(PutEventsAction.ID, PARAMETERS, "eventbridge", Objects.requireNonNull(registry, "registry"));
    }

    private static List<String> parameters() {
        List<String> names = new ArrayList<>(PutEventsAction.PARAMETERS);
        names.add("resultPrefix");
        return List.copyOf(names);
    }

    @Override
    int longestResult() {
        return LONGEST_RESULT;
    }

    @Override
    void run(
            AwsEventbridgeRegistry registry,
            Map<String, Object> parameters,
            DelegateExecution execution,
            String prefix) {
        PutEventsOutcome outcome = PutEventsAction.execute(registry, parameters, false);
        PutEventsResult result = outcome.result();
        if (result == null) {
            return;
        }
        int limit = registry.stringVariableLimit();
        setResult(
                execution, prefix + "FailedEntryCount", () -> result.failures().size());
        if (result.confirmationReadable()) {
            setResult(
                    execution,
                    prefix + "EventIds",
                    () -> LongText.textValue(json(result.eventIds()), limit, Context.getProcessEngineConfiguration()));
        } else {
            LOG.warn(
                    "{}: AWS accepted the events but did not return an id for each of them: '{}EventIds' stays unset",
                    PutEventsAction.ID,
                    prefix);
        }
        if (!result.failures().isEmpty()) {
            setResult(
                    execution,
                    prefix + "FailedEntries",
                    () -> LongText.textValue(json(failures(result)), limit, Context.getProcessEngineConfiguration()));
        }
    }

    private static List<Map<String, Object>> failures(PutEventsResult result) {
        List<Map<String, Object>> failures = new ArrayList<>();
        for (EntryFailure failure : result.failures()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("index", failure.index());
            entry.put("errorCode", failure.errorCode());
            failures.add(entry);
        }
        return failures;
    }

    private static String json(Object value) {
        try {
            return Values.MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new AwsEventbridgeException(
                    "cannot write the result as JSON (" + Values.describeJsonError(e) + ")", RedactedCause.of(e));
        }
    }
}
