/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.inbound;

import io.github.kthoms.operaton.connector.telegram.TelegramCall;
import io.github.kthoms.operaton.connector.telegram.TelegramClient;
import io.github.kthoms.operaton.connector.telegram.TelegramException;
import io.github.kthoms.operaton.connector.telegram.TelegramOperation;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.MessageCorrelationBuilderImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.ExecutionQuery;
import org.operaton.bpm.engine.runtime.MessageCorrelationBuilder;
import org.operaton.bpm.engine.runtime.ProcessInstantiationBuilder;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns the updates of one bot into engine calls: finds the first route that applies, starts the process or correlates
 * the message, and answers a handled button press. The framework-neutral core of the inbound side; the poller and the
 * webhook handler feed it.
 *
 * <p>Delivery is at-least-once. An update that is handled is remembered (in memory) so that a redelivery is dropped; an
 * update whose handling fails is not, so the next delivery tries again. Thread-safe: the routes are immutable, the engine
 * services are, and the remembered ids are guarded.
 */
public final class UpdateDispatcher {

    /** What became of an update. */
    public enum Outcome {
        /** A process instance was started. */
        STARTED,
        /** A message was delivered to a waiting process instance. */
        CORRELATED,
        /** A correlating route found no waiting instance (for example a button that is no longer valid): dropped. */
        NO_TARGET,
        /** No route applies: dropped. */
        UNHANDLED,
        /** The update was handled before: dropped. */
        DUPLICATE
    }

    private static final Logger LOG = LoggerFactory.getLogger(UpdateDispatcher.class);

    /** Width of the engine's business key column ({@code BUSINESS_KEY_}, 255 on every supported database). */
    static final int MAX_BUSINESS_KEY_LENGTH = 255;

    private final String bot;
    private final TelegramClient client;
    private final List<CompiledRoute> routes;
    private final RuntimeService runtimeService;
    private final ProcessEngineConfigurationImpl engineConfiguration;
    private final int stringVariableLimit;
    private final SeenUpdates seen;

    UpdateDispatcher(
            String bot,
            TelegramClient client,
            List<CompiledRoute> routes,
            RuntimeService runtimeService,
            ProcessEngineConfigurationImpl engineConfiguration,
            int stringVariableLimit,
            int seenUpdates) {
        this.bot = Objects.requireNonNull(bot, "bot");
        this.client = Objects.requireNonNull(client, "client");
        this.routes = List.copyOf(routes);
        this.runtimeService = Objects.requireNonNull(runtimeService, "runtimeService");
        this.engineConfiguration = Objects.requireNonNull(engineConfiguration, "engineConfiguration");
        this.stringVariableLimit = stringVariableLimit;
        this.seen = new SeenUpdates(seenUpdates);
    }

    /** The update types the routes of this bot handle, for {@code allowed_updates}. */
    public List<String> allowedUpdates() {
        return routes.stream().map(route -> route.type().field()).distinct().toList();
    }

    /**
     * Handles one update.
     *
     * @param update the Bot API {@code Update} object
     * @return what became of it
     * @throws UpdateRejectedException when the update cannot be handled and a retry would not help
     * @throws RuntimeException for any other failure; the update is then not remembered, so a redelivery is handled
     */
    public Outcome handle(Map<String, Object> update) {
        TelegramUpdate view = TelegramUpdate.of(update);
        if (!seen.begin(view.updateId())) {
            LOG.debug("Telegram bot '{}': update {} was handled before, dropped", bot, view.updateId());
            return Outcome.DUPLICATE;
        }
        try {
            Outcome outcome = route(view);
            seen.done(view.updateId());
            return outcome;
        } catch (RuntimeException e) {
            seen.abort(view.updateId());
            throw e;
        }
    }

    private Outcome route(TelegramUpdate update) {
        boolean senderRefused = false;
        for (CompiledRoute route : routes) {
            CompiledRoute.Match match = route.match(update);
            if (!match.matched()) {
                continue;
            }
            if (!route.senderAllowed(update)) {
                senderRefused = true;
                continue;
            }
            return handle(route, update, match.matcher());
        }
        if (senderRefused) {
            LOG.warn(
                    "Telegram bot '{}': update {} ({}) matched a route, but its sender is not allowed; dropped",
                    bot,
                    update.updateId(),
                    update.type().field());
        } else {
            LOG.debug("Telegram bot '{}': update {} matched no route, dropped", bot, update.updateId());
        }
        return Outcome.UNHANDLED;
    }

    private Outcome handle(CompiledRoute route, TelegramUpdate update, Matcher matcher) {
        try {
            return handleMatched(route, update, matcher);
        } catch (UpdateRejectedException rejected) {
            // Never retried, so the button press can be answered safely: without an answer the client keeps the
            // spinner on the button and the user never learns that the press was refused.
            if (update.type() == UpdateType.CALLBACK_QUERY && route.answerCallback()) {
                answer(route, update, route.unmatchedAnswerText(), true);
            }
            throw rejected;
        }
    }

    private Outcome handleMatched(CompiledRoute route, TelegramUpdate update, Matcher matcher) {
        String businessKey = route.businessKey() == null ? null : businessKey(route, update, matcher);
        Map<String, Object> variables = variables(route, update, matcher);
        Outcome outcome = switch (route.target()) {
            case START_PROCESS -> {
                ProcessInstantiationBuilder builder = runtimeService.createProcessInstanceByKey(route.targetName());
                if (route.tenantId() != null) {
                    builder.processDefinitionTenantId(route.tenantId());
                }
                if (businessKey != null) {
                    builder.businessKey(businessKey);
                }
                builder.setVariables(variables).execute();
                yield Outcome.STARTED;
            }
            case START_MESSAGE -> {
                MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(route.targetName());
                if (route.tenantId() != null) {
                    builder.tenantId(route.tenantId());
                }
                builder.setVariables(variables).correlateStartMessage();
                yield Outcome.STARTED;
            }
            case CORRELATE -> correlate(route, update, matcher, businessKey, variables);
        };
        LOG.debug(
                "Telegram bot '{}': update {} handled by route '{}': {}", bot, update.updateId(), route.id(), outcome);
        if (update.type() == UpdateType.CALLBACK_QUERY && route.answerCallback()) {
            answer(
                    route,
                    update,
                    outcome == Outcome.NO_TARGET ? route.unmatchedAnswerText() : route.answerText(),
                    outcome == Outcome.NO_TARGET);
        }
        return outcome;
    }

    /** The business key: refused, never cut, when it is wider than the engine's column. */
    private String businessKey(CompiledRoute route, TelegramUpdate update, Matcher matcher) {
        String key = route.businessKey().eval(update, matcher, route.id()).toString();
        if (key.length() > MAX_BUSINESS_KEY_LENGTH) {
            throw new UpdateRejectedException("Route '" + route.id() + "': the business key '"
                    + route.businessKey().source() + "' of update " + update.updateId() + " has " + key.length()
                    + " characters, more than the " + MAX_BUSINESS_KEY_LENGTH
                    + " the engine stores; use a shorter value (a pattern group, chatId, updateId) as business key");
        }
        return key;
    }

    /**
     * The correlation keys: a text longer than {@code string-variable-limit} is refused, because no process variable
     * stored as a string can be equal to it and the correlation would silently find no instance.
     */
    private Map<String, Object> correlationKeys(CompiledRoute route, TelegramUpdate update, Matcher matcher) {
        Map<String, Object> values = new LinkedHashMap<>();
        route.correlationKeys().forEach((name, ref) -> {
            Object value = ref.eval(update, matcher, route.id());
            if (value instanceof String text && text.length() > stringVariableLimit) {
                throw new UpdateRejectedException("Route '" + route.id() + "': correlation key '" + name + "' ('"
                        + ref.source() + "') of update " + update.updateId() + " has " + text.length()
                        + " characters, more than the string-variable-limit of " + stringVariableLimit
                        + "; no waiting instance can hold such a string variable");
            }
            values.put(name, value);
        });
        return values;
    }

    /**
     * The variables: a text longer than {@code string-variable-limit} is stored whole as an object value in the JSON
     * data format (as the other connectors of this repository do), never cut. That needs the engine's JSON serializer
     * (Spin); without it the update is refused loudly instead of losing text.
     */
    private Map<String, Object> variables(CompiledRoute route, TelegramUpdate update, Matcher matcher) {
        Map<String, Object> values = new LinkedHashMap<>();
        route.variables().forEach((name, ref) -> {
            Object value = ref.eval(update, matcher, route.id());
            if (value instanceof String text && text.length() > stringVariableLimit) {
                value = longText(route, update, name, ref, text);
            }
            values.put(name, value);
        });
        return values;
    }

    private ObjectValue longText(CompiledRoute route, TelegramUpdate update, String name, ValueRef ref, String text) {
        ObjectValue value = Variables.objectValue(text)
                .serializationDataFormat(Variables.SerializationDataFormats.JSON)
                .create();
        String refusal = "Route '" + route.id() + "': variable '" + name + "' ('" + ref.source() + "') of update "
                + update.updateId() + " has " + text.length() + " characters, more than the string-variable-limit of "
                + stringVariableLimit + ", and the engine has no serializer for the data format application/json to"
                + " store it whole; add operaton-engine-plugin-spin and operaton-spin-dataformat-json-jackson to the"
                + " engine, or raise string-variable-limit (at most 4000)";
        try {
            if (engineConfiguration.getVariableSerializers().findSerializerForValue(value) == null) {
                throw new UpdateRejectedException(refusal);
            }
        } catch (ProcessEngineException e) {
            throw new UpdateRejectedException(refusal, e);
        }
        return value;
    }

    private Outcome correlate(
            CompiledRoute route,
            TelegramUpdate update,
            Matcher matcher,
            String businessKey,
            Map<String, Object> variables) {
        Map<String, Object> keys = correlationKeys(route, update, matcher);
        MessageCorrelationBuilder builder = runtimeService.createMessageCorrelation(route.targetName());
        if (route.tenantId() != null) {
            builder.tenantId(route.tenantId());
        }
        if (businessKey != null) {
            builder.processInstanceBusinessKey(businessKey);
        }
        keys.forEach(builder::processInstanceVariableEquals);
        // A correlating route must only ever reach a waiting instance. Without this the engine falls back to a message
        // start event of the same name when no execution matches, and the route would start a process.
        executionsOnly(builder);
        try {
            builder.setVariables(variables).correlateWithResult();
            return Outcome.CORRELATED;
        } catch (MismatchingMessageCorrelationException mismatch) {
            ExecutionQuery query = runtimeService
                    .createExecutionQuery()
                    .messageEventSubscriptionName(route.targetName())
                    .active();
            if (route.tenantId() != null) {
                query.tenantIdIn(route.tenantId());
            }
            if (businessKey != null) {
                query.processInstanceBusinessKey(businessKey);
            }
            keys.forEach(query::processVariableValueEquals);
            long waiting = query.count();
            if (waiting == 0) {
                LOG.info(
                        "Telegram bot '{}': update {} found no instance waiting for message '{}' (route '{}'), dropped",
                        bot,
                        update.updateId(),
                        route.targetName(),
                        route.id());
                return Outcome.NO_TARGET;
            }
            if (waiting > 1) {
                throw new UpdateRejectedException(
                        "Route '" + route.id() + "': " + waiting + " process instances wait for message '"
                                + route.targetName() + "' with the update's business key and correlation keys;"
                                + " the correlation must identify exactly one",
                        mismatch);
            }
            throw mismatch;
        }
    }

    /**
     * Restricts the correlation to waiting executions. The public builder interface has no such switch; the implementation
     * class has it on every supported minor (2.0, 2.1, 2.2).
     */
    private static void executionsOnly(MessageCorrelationBuilder builder) {
        if (!(builder instanceof MessageCorrelationBuilderImpl impl)) {
            throw new IllegalStateException("the engine's message correlation builder is a "
                    + builder.getClass().getName() + ": only " + MessageCorrelationBuilderImpl.class.getName()
                    + " can be restricted to waiting executions, which correlating routes need");
        }
        impl.executionsOnly();
    }

    /**
     * Answers the button press. The press was handled already, so a failure here is logged and never retried: retrying the
     * update would start the process or correlate the message a second time.
     */
    private void answer(CompiledRoute route, TelegramUpdate update, String text, boolean alert) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("callback_query_id", update.callbackQueryId());
        if (text != null) {
            fields.put("text", text);
            if (alert) {
                fields.put("show_alert", true);
            }
        }
        try {
            client.execute(new TelegramCall(TelegramOperation.ANSWER_CALLBACK_QUERY, bot, fields, null, Set.of()));
        } catch (TelegramException e) {
            LOG.warn(
                    "Telegram bot '{}': update {} was handled by route '{}', but answering the button press failed: {}",
                    bot,
                    update.updateId(),
                    route.id(),
                    e.getMessage());
        } catch (RuntimeException e) {
            // Any other failure must not reach handle() either: it would forget the update and the redelivery would
            // start the process or correlate the message a second time.
            LOG.error(
                    "Telegram bot '{}': update {} was handled by route '{}', but answering the button press failed"
                            + " unexpectedly",
                    bot,
                    update.updateId(),
                    route.id(),
                    e);
        }
    }

    /**
     * Whether a failure is temporary: the engine could not do its work right now and the same update may succeed later
     * (optimistic locking, a database that is briefly unavailable).
     */
    public static boolean isTransient(Throwable failure) {
        List<Throwable> seenCauses = new ArrayList<>();
        for (Throwable t = failure; t != null && !seenCauses.contains(t); t = t.getCause()) {
            seenCauses.add(t);
            if (t instanceof OptimisticLockingException
                    || t instanceof SQLTransientException
                    || t instanceof SQLRecoverableException
                    || t instanceof SQLNonTransientConnectionException) {
                return true;
            }
        }
        return false;
    }
}
