/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/**
 * The classes into which Graph API error answers of the WhatsApp Business Cloud API are mapped. {@link #retryable()}
 * kinds may succeed later (the job retry takes over); the others never will without a change of the input, the
 * template, the token or the recipient, and are the ones {@code bpmnErrorOn} can turn into a BPMN error.
 */
public enum WhatsappErrorKind {
    /** HTTP 429 or the throttling codes 4, 80007, 130429, 131048 and 131056. Retryable. */
    RATE_LIMITED(true),
    /** HTTP 5xx and the codes 1, 2 and 131000 (an unknown or temporary failure on Meta's side). Retryable. */
    TEMPORARY(true),
    /** The access token is invalid or expired or lacks a permission: HTTP 401 and the codes 0, 10, 190 and 200 to 299. */
    AUTHENTICATION(false),
    /** A malformed or invalid request: code 100, 131008, 131009 and any other HTTP 400 not listed elsewhere. */
    INVALID_REQUEST(false),
    /** The recipient cannot receive the message: codes 131026 (undeliverable) and 131030 (not in the allowed list). */
    RECIPIENT(false),
    /** A free-form message outside the 24-hour customer service window: code 131047. */
    OUTSIDE_WINDOW(false),
    /** The template does not exist, is not approved or its parameters do not match: codes 132000 to 132099. */
    TEMPLATE(false),
    /** Any other error answer. */
    OTHER(false);

    private static final Set<Integer> RATE_CODES = Set.of(4, 80007, 130429, 131048, 131056);
    private static final Set<Integer> TEMPORARY_CODES = Set.of(1, 2, 131000);
    private static final Set<Integer> AUTH_CODES = Set.of(0, 10, 190);

    private final boolean retryable;

    WhatsappErrorKind(boolean retryable) {
        this.retryable = retryable;
    }

    /** Whether a later retry may succeed. */
    public boolean retryable() {
        return retryable;
    }

    /** The BPMN error code, {@code WHATSAPP_<KIND>}. */
    public String bpmnErrorCode() {
        return "WHATSAPP_" + name();
    }

    /**
     * Classifies an error answer.
     *
     * @param httpStatus the HTTP status of the answer
     * @param graphCode the Graph API {@code error.code}, or {@code null} when the answer carried none
     */
    static WhatsappErrorKind of(int httpStatus, Integer graphCode) {
        if (httpStatus == 429 || graphCode != null && RATE_CODES.contains(graphCode)) {
            return RATE_LIMITED;
        }
        if (httpStatus >= 500 || graphCode != null && TEMPORARY_CODES.contains(graphCode)) {
            return TEMPORARY;
        }
        if (graphCode != null) {
            if (AUTH_CODES.contains(graphCode) || graphCode >= 200 && graphCode <= 299) {
                return AUTHENTICATION;
            }
            if (graphCode == 131026 || graphCode == 131030) {
                return RECIPIENT;
            }
            if (graphCode == 131047) {
                return OUTSIDE_WINDOW;
            }
            if (graphCode >= 132000 && graphCode <= 132099) {
                return TEMPLATE;
            }
            if (graphCode == 100 || graphCode == 131008 || graphCode == 131009) {
                return INVALID_REQUEST;
            }
        }
        if (httpStatus == 401 || httpStatus == 403) {
            return AUTHENTICATION;
        }
        return httpStatus == 400 ? INVALID_REQUEST : OTHER;
    }

    /** Parses a name such as {@code template} or {@code OUTSIDE_WINDOW}; only non-retryable kinds can be selected. */
    static WhatsappErrorKind parse(String name) {
        String normalized = name.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        WhatsappErrorKind kind;
        try {
            kind = valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new WhatsappBusinessException("Unknown bpmnErrorOn value '" + name + "'; supported: "
                    + Arrays.stream(values()).filter(k -> !k.retryable).toList()
                    + " (a list or a comma separated text)");
        }
        if (kind.retryable) {
            throw new WhatsappBusinessException("bpmnErrorOn value '" + name
                    + "' is retryable and cannot become a BPMN error: the job retry handles it; supported: "
                    + Arrays.stream(values()).filter(k -> !k.retryable).toList());
        }
        return kind;
    }
}
