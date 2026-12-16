/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.delegate;

import io.github.kthoms.operaton.connector.sms.DeliveryMode;
import io.github.kthoms.operaton.connector.sms.SmsMessage;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import io.github.kthoms.operaton.connector.sms.SmsSender;
import io.github.kthoms.operaton.connector.sms.internal.LongText;
import io.github.kthoms.operaton.connector.sms.internal.SmsParams;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link JavaDelegate} alternative to the {@code sms-send} connector. It reads the same
 * parameters from the service task's input parameters ({@code operaton:inputOutput}) and writes the
 * results as process variables {@code <resultPrefix><Name>} (default prefix {@code sms}): {@code
 * smsReference}, {@code smsProvider}, {@code smsConfig}, {@code smsDeliveryMode}, {@code smsMessageId} and {@code
 * smsProviderStatus} (both {@code null} with {@code JOB}, which sends after the task).
 *
 * <p>A text longer than the registry's string-variable-limit (default 2000 characters) is stored as an object value
 * in the JSON data format that reads back as the same string; that needs Spin JSON in the engine. Sending changes
 * the world, so a send whose result may need it is refused before the provider is called when the engine has no
 * JSON serializer: a failure to store the result after the provider accepted the message would make the job retry
 * send it again.
 *
 * <p>After the provider accepted the message nothing fails the job any more: a result text that cannot be stored
 * because the engine has no JSON serializer is logged at WARN (the SMS reference, the configuration and the provider
 * message id) and its variable is left unset, the other variables are still set.
 *
 * <p>Stateless, so safe as a singleton bean or when instantiated per class name.
 */
public class SmsSendDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private static final Logger LOG = LoggerFactory.getLogger(SmsSendDelegate.class);
    private static final int MAX_LOGGED_ID_LENGTH = 200;

    private final SmsProviderRegistry registry;

    /** Finds the providers through the engine that runs the task. */
    public SmsSendDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public SmsSendDelegate(SmsProviderRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        SmsProviderRegistry providers = registry != null ? registry : SmsProviderRegistry.current();
        SmsMessage message = SmsParams.message(parameters, providers, Set.of(RESULT_PREFIX));
        DeliveryMode mode = SmsParams.deliveryMode(parameters);
        int limit = providers.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        SmsProviderRegistry.Entry entry = providers.entry(message.config());
        int resultLength = SmsSender.longestResultText(entry, mode);
        if (resultLength > limit) {
            // sending changes the world: find out that the engine cannot store the result now, not after the
            // provider accepted the message, because the job retry would send it again
            LongText.requireStorable(
                    configuration,
                    "sms-send",
                    "the result may hold a text of " + resultLength
                            + " characters and the string-variable-limit is only " + limit,
                    resultLength);
        }
        SmsSender.Dispatch dispatch = new SmsSender(providers).send(message, mode, execution);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "sms"
                : configured.toString().trim();
        Map<String, Object> variables = new LinkedHashMap<>();
        for (Map.Entry<String, Object> result : dispatch.toMap().entrySet()) {
            String name = prefix
                    + result.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                    + result.getKey().substring(1);
            try {
                variables.put(name, LongText.value(result.getValue(), limit, configuration));
            } catch (LongText.MissingSerializerException e) {
                // ERR-9: the provider accepted the message, a failure now would make the job retry send it again;
                // only this variable is left unset, every other failure still fails loudly
                LOG.warn(
                        "SMS {} was accepted by '{}' (provider message id: {}) but the engine cannot store its result"
                                + " '{}' as variable '{}' ({} characters, more than the string-variable-limit of {}):"
                                + " no JSON serializer (Spin); leaving the variable unset",
                        dispatch.reference(),
                        dispatch.config(),
                        LongText.printable(
                                dispatch.result() == null
                                        ? null
                                        : dispatch.result().messageId(),
                                MAX_LOGGED_ID_LENGTH),
                        result.getKey(),
                        name,
                        ((String) result.getValue()).length(),
                        limit);
            }
        }
        variables.forEach(execution::setVariable);
    }
}
