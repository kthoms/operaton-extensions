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
 * <p>Stateless, so safe as a singleton bean or when instantiated per class name.
 */
public class SmsSendDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    /** {@code <processInstanceId>:<statusMessageName>:<nonce>}: 64 + 1 + 30 + 1 + 16 characters at most. */
    private static final int MAX_REFERENCE_LENGTH = 112;

    private static final int TWILIO_SID_LENGTH = 34;
    private static final int ASSUMED_VONAGE_ID_LENGTH = 64;
    private static final int ASSUMED_GATEWAY_TEXT_LENGTH = 255;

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
        int resultLength = longestResultText(entry, mode);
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
            variables.put(
                    prefix
                            + result.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + result.getKey().substring(1),
                    LongText.value(result.getValue(), limit, configuration));
        }
        variables.forEach(execution::setVariable);
    }

    /**
     * The length of the longest result text of this send, known before the call: the reference (at most 112
     * characters), the configuration name and provider id, and with {@code IMMEDIATE} the message id and status the
     * provider answers with. The answer is not checked by the provider classes: a Twilio SID has 34 characters, a
     * Vonage message id is assumed to fit {@value #ASSUMED_VONAGE_ID_LENGTH} (its 17 character example), the id and
     * status of an HTTP gateway, which the operator's gateway defines, {@value #ASSUMED_GATEWAY_TEXT_LENGTH}.
     */
    private static int longestResultText(SmsProviderRegistry.Entry entry, DeliveryMode mode) {
        int longest = Math.max(
                MAX_REFERENCE_LENGTH,
                Math.max(entry.name().length(), entry.provider().id().length()));
        if (mode == DeliveryMode.IMMEDIATE) {
            longest = Math.max(
                    longest,
                    switch (entry.provider().id()) {
                        case "twilio" -> TWILIO_SID_LENGTH;
                        case "vonage" -> ASSUMED_VONAGE_ID_LENGTH;
                        default -> ASSUMED_GATEWAY_TEXT_LENGTH;
                    });
        }
        return longest;
    }
}
