/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.delegate;

import io.github.kthoms.operaton.connector.pushnotifications.PushMessage;
import io.github.kthoms.operaton.connector.pushnotifications.PushNotificationsException;
import io.github.kthoms.operaton.connector.pushnotifications.PushRegistry;
import io.github.kthoms.operaton.connector.pushnotifications.PushSender;
import io.github.kthoms.operaton.connector.pushnotifications.internal.PushParams;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * The {@link JavaDelegate} alternative to the {@code push-send} connector. It reads the same parameters from the
 * service task's input parameters ({@code operaton:inputOutput}) and writes the results as process variables {@code
 * <resultPrefix><Name>} (default prefix {@code push}): {@code pushConfig}, {@code pushProvider}, {@code
 * pushSentCount}, {@code pushInvalidCount}, {@code pushFailedCount}, {@code pushResults} (a list of maps), {@code
 * pushInvalidTokens} and {@code pushFailedTokens} (lists of strings).
 *
 * <p>Only the parameters of the operation are read from the local variables; other local variables belong to the
 * modeller and are left alone, except those whose name is a credential or an endpoint ({@code token}, {@code
 * password}, {@code secret}, {@code url}, and the names of the provider settings, compared case-insensitively and
 * without {@code -} and {@code _}): those are refused, because such
 * values are configuration, never call input.
 *
 * <p>Stateless, so safe as a singleton bean or when instantiated per class name.
 */
public class PushSendDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private static final Set<String> REFUSED = Set.of(
            "token",
            "password",
            "secret",
            "url",
            "apikey",
            "baseurl",
            "testbaseurl",
            "serviceaccountjson",
            "privatekey",
            "keyid",
            "teamid",
            "topic",
            "environment");

    private final PushRegistry registry;

    /** Finds the providers through the engine that runs the task. */
    public PushSendDelegate() {
        this(null);
    }

    /** Uses the given registry, for example the Spring bean. */
    public PushSendDelegate(PushRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        for (String name : locals.keySet()) {
            // private_key, private-key, PrivateKey and privatekey are the same name
            if (REFUSED.contains(name.replaceAll("[-_]", "").toLowerCase(Locale.ROOT))) {
                throw new PushNotificationsException("The local variable '" + name
                        + "' of the push task is a credential or endpoint name; these are configuration"
                        + " (operaton.extensions.connector.push-notifications), never call input: rename the variable");
            }
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (String name : PushParams.PARAMETERS) {
            if (locals.containsKey(name)) {
                parameters.put(name, locals.get(name));
            }
        }
        PushMessage message = PushParams.fromKnown(parameters);
        Object configured = locals.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "push"
                : configured.toString().trim();
        PushRegistry providers = registry != null ? registry : PushRegistry.current();
        PushSender.Dispatch dispatch = new PushSender(providers).send(message);
        dispatch.toMap()
                .forEach((key, value) -> execution.setVariable(
                        prefix + key.substring(0, 1).toUpperCase(Locale.ROOT) + key.substring(1), value));
    }
}
