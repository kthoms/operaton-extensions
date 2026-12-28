/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import io.github.kthoms.operaton.connector.awseventbridge.internal.RedactedCause;
import java.util.regex.Pattern;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.awscore.exception.AwsServiceException;
import software.amazon.awssdk.core.exception.SdkException;

/** Describes what AWS answered without its text: an exception message of the SDK quotes the answer of the service. */
final class Remote {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private Remote() {}

    /** The exception as a cause without its message: see {@link RedactedCause}. */
    static RedactedCause redacted(Throwable original) {
        return RedactedCause.of(original);
    }

    /** The value when it is a plain identifier, else {@code null}. */
    static String identifier(String value) {
        return value != null && IDENTIFIER.matcher(value).matches() ? value : null;
    }

    /** HTTP status, error code and request id of a service error; the class names of a client-side failure. */
    static String describe(SdkException e) {
        if (e instanceof AwsServiceException service) {
            AwsErrorDetails details = service.awsErrorDetails();
            String code = details == null ? null : identifier(details.errorCode());
            String requestId = identifier(service.requestId());
            return "AWS answered HTTP " + service.statusCode() + (code != null ? " " + code : "")
                    + (requestId != null ? " (request id " + requestId + ")" : "");
        }
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return "no usable answer from AWS (" + e.getClass().getSimpleName()
                + (root != e ? ", caused by " + root.getClass().getSimpleName() : "") + ")";
    }

    /** The error code of a failed entry when it is a plain identifier, else {@code Unknown}. */
    static String code(String errorCode) {
        String code = identifier(errorCode);
        return code == null ? "Unknown" : code;
    }

    /** A value for the log: cut to 64 characters, control characters replaced. */
    static String shown(String value) {
        if (value == null) {
            return "-";
        }
        String cut = value.length() > 64 ? value.substring(0, 64) + "..." : value;
        return CONTROL.matcher(cut).replaceAll("?");
    }
}
