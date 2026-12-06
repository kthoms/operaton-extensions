/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import java.time.Duration;
import java.util.Locale;

/** Twilio answered, and the answer is a failure (HTTP 4xx/5xx with Twilio's error body). */
public class TwilioApiException extends TwilioException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final Integer twilioCode;
    private final String moreInfo;
    private final transient Duration retryAfter;

    /**
     * @param twilioCode Twilio's own error code (for example 21211); may be {@code null} when the body was no
     *     Twilio error
     * @param moreInfo the documentation URL Twilio names for the code; may be {@code null}
     * @param retryAfter the wait the service asked for last; may be {@code null}
     */
    public TwilioApiException(
            String message, int httpStatus, Integer twilioCode, String moreInfo, Duration retryAfter) {
        super(message);
        this.httpStatus = httpStatus;
        this.twilioCode = twilioCode;
        this.moreInfo = moreInfo;
        this.retryAfter = retryAfter;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** Twilio's error code, for example {@code 21211} (invalid 'To' number), or {@code null}. */
    public Integer getTwilioCode() {
        return twilioCode;
    }

    public String getMoreInfo() {
        return moreInfo;
    }

    /** The wait the service asked for in its last answer, or {@code null}. */
    public Duration getRetryAfter() {
        return retryAfter;
    }

    /**
     * The short name that selects this failure by HTTP status in the {@code bpmnErrorOn} parameter ({@code
     * BAD_REQUEST}, {@code FORBIDDEN}, {@code NOT_FOUND}, {@code CONFLICT}), or {@code null} when the status can
     * never become a BPMN error (authentication, throttling, server errors).
     */
    public String errorKind() {
        return switch (httpStatus) {
            case 400 -> "BAD_REQUEST";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            default -> null;
        };
    }

    /**
     * Whether this failure may become a BPMN error at all: an HTTP 4xx answer that is neither an authentication
     * failure (401, Twilio code 20003) nor throttling (429 with code 20429 or without a Twilio code). Server errors
     * (5xx) never qualify. A 429 with another code is a business result, for example Verify's 60202 "max check
     * attempts reached", and qualifies.
     */
    public boolean mayBecomeBpmnError() {
        if (httpStatus < 400 || httpStatus > 499 || httpStatus == 401) {
            return false;
        }
        if (twilioCode != null && neverBpmnErrorCode(twilioCode)) {
            return false;
        }
        return !(httpStatus == 429 && twilioCode == null);
    }

    /**
     * Twilio codes that name an authentication failure (20003), throttling (20429) or a server error (20500 to 20599):
     * they can never be selected in {@code bpmnErrorOn}.
     */
    public static boolean neverBpmnErrorCode(int code) {
        return code == 20003 || code == 20429 || (code >= 20500 && code <= 20599);
    }

    /**
     * The BPMN error code when {@code selector} (a kind name or a Twilio error code in {@code bpmnErrorOn}) selects
     * this failure: {@code TWILIO_} plus the kind or the code, for example {@code TWILIO_NOT_FOUND} or {@code
     * TWILIO_21610}; {@code null} when it does not select it or when the failure {@linkplain #mayBecomeBpmnError()
     * may not become a BPMN error}.
     */
    public String bpmnErrorCodeFor(String selector) {
        if (!mayBecomeBpmnError()) {
            return null;
        }
        String normalized = selector.toUpperCase(Locale.ROOT).replace('-', '_');
        if (twilioCode != null && normalized.equals(twilioCode.toString())) {
            return "TWILIO_" + twilioCode;
        }
        String kind = errorKind();
        if (kind != null && normalized.equals(kind)) {
            return "TWILIO_" + kind;
        }
        return null;
    }
}
