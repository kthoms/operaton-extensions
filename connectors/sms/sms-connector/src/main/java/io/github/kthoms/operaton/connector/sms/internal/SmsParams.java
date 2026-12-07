/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.internal;

import io.github.kthoms.operaton.connector.sms.DeliveryMode;
import io.github.kthoms.operaton.connector.sms.SmsException;
import io.github.kthoms.operaton.connector.sms.SmsMessage;
import io.github.kthoms.operaton.connector.sms.SmsProviderRegistry;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Reads the {@code sms-send} parameters shared by the connector and the delegate. Not API. */
public final class SmsParams {

    public static final String CONFIG = "config";
    public static final String TO = "to";
    public static final String FROM = "from";
    public static final String TEXT = "text";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String STATUS_MESSAGE_NAME = "statusMessageName";

    private static final Set<String> PARAMETERS = Set.of(CONFIG, TO, FROM, TEXT, DELIVERY_MODE, STATUS_MESSAGE_NAME);

    private SmsParams() {}

    /** The message described by {@code parameters}; rejects unknown names except {@code extra}. */
    public static SmsMessage message(Map<String, Object> parameters, SmsProviderRegistry registry, Set<String> extra) {
        Set<String> allowed = new HashSet<>(PARAMETERS);
        allowed.addAll(extra);
        Set<String> unknown = new TreeSet<>(parameters.keySet());
        unknown.removeAll(allowed);
        if (!unknown.isEmpty()) {
            throw new SmsException(
                    "Unknown SMS parameter(s) " + unknown + "; supported are " + new TreeSet<>(PARAMETERS));
        }
        String config = text(parameters, CONFIG);
        String statusMessageName = text(parameters, STATUS_MESSAGE_NAME);
        if (statusMessageName == null) {
            statusMessageName = registry.entry(config).config().getStatusMessageName();
        }
        return new SmsMessage(
                config, text(parameters, TO), text(parameters, FROM), rawText(parameters, TEXT), statusMessageName);
    }

    /** The delivery mode parameter, {@link DeliveryMode#JOB} when it is not given. */
    public static DeliveryMode deliveryMode(Map<String, Object> parameters) {
        String mode = text(parameters, DELIVERY_MODE);
        if (mode == null) {
            return DeliveryMode.JOB;
        }
        try {
            return DeliveryMode.valueOf(mode.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new SmsException("The SMS parameter 'deliveryMode' must be JOB or IMMEDIATE, not '" + mode + "'");
        }
    }

    /** A trimmed text parameter; {@code null} when absent or blank. */
    private static String text(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new SmsException("The SMS parameter '" + name + "' must be a string, not "
                    + value.getClass().getSimpleName());
        }
        return text.isBlank() ? null : text.trim();
    }

    /** The text parameter as given (inner whitespace and line breaks are content). */
    private static String rawText(Map<String, Object> parameters, String name) {
        Object value = parameters.get(name);
        if (value == null) {
            throw new SmsException("The SMS parameter '" + name + "' is missing");
        }
        if (!(value instanceof String text)) {
            throw new SmsException("The SMS parameter '" + name + "' must be a string, not "
                    + value.getClass().getSimpleName());
        }
        return text;
    }
}
