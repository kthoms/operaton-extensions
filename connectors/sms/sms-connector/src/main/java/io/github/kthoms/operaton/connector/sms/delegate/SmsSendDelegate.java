/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.delegate;

import io.github.kthoms.operaton.connector.sms.SmsMessage;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import io.github.kthoms.operaton.connector.sms.SmsSender;
import io.github.kthoms.operaton.connector.sms.internal.SmsParams;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * The {@link JavaDelegate} alternative to the {@code sms-send} connector. It reads the same
 * parameters from the service task's input parameters ({@code operaton:inputOutput}) and writes the
 * results as process variables {@code <resultPrefix><Name>} (default prefix {@code sms}): {@code
 * smsReference}, {@code smsProvider}, {@code smsConfig}, {@code smsDeliveryMode}, {@code smsMessageId} and {@code
 * smsProviderStatus} (both {@code null} with {@code JOB}, which sends after the task).
 *
 * <p>Stateless, so safe as a singleton bean or when instantiated per class name.
 */
public class SmsSendDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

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
        SmsSender.Dispatch dispatch =
                new SmsSender(providers).send(message, SmsParams.deliveryMode(parameters), execution);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "sms"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : dispatch.toMap().entrySet()) {
            execution.setVariable(
                    prefix
                            + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                            + entry.getKey().substring(1),
                    entry.getValue());
        }
    }
}
