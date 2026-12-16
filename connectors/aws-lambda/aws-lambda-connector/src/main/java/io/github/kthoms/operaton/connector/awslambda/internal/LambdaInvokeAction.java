/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda.internal;

import io.github.kthoms.operaton.connector.awslambda.InvocationType;
import io.github.kthoms.operaton.connector.awslambda.InvokeCall;
import io.github.kthoms.operaton.connector.awslambda.InvokeResult;
import io.github.kthoms.operaton.connector.awslambda.LambdaConnection;
import io.github.kthoms.operaton.connector.awslambda.LambdaConnectorException;
import io.github.kthoms.operaton.connector.awslambda.LambdaRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.variable.value.FileValue;

/**
 * The invocation shared by the connector and the delegate: request parameters in, response
 * parameters out, a function error as a {@link BpmnError}. Not API; the parameters and results are
 * documented in the README.
 */
public final class LambdaInvokeAction {

    /** The connector id. */
    public static final String ID = "lambda-invoke";

    /** The BPMN error code when the function's error document names no {@code errorType}. */
    public static final String DEFAULT_ERROR_CODE = "LambdaFunctionError";

    /** The {@code X-Amz-Function-Error} value of an error the function raised and returned deliberately. */
    private static final String HANDLED = "Handled";

    /** The parameters of the operation; any other name on a call fails it. */
    public static final Set<String> PARAMETER_NAMES = Set.of(
            "connection",
            "functionName",
            "qualifier",
            "invocationType",
            "payload",
            "clientContext",
            "logTail",
            "onFunctionError");

    private LambdaInvokeAction() {}

    /** Runs with the registry of the engine that executes the current command. */
    public static Map<String, Object> execute(Map<String, Object> parameters) {
        return execute(LambdaRegistry.current(), parameters);
    }

    public static Map<String, Object> execute(LambdaRegistry registry, Map<String, Object> parameters) {
        Params p = new Params(ID, parameters);
        p.rejectUnknown(PARAMETER_NAMES);
        LambdaConnection connection = registry.connection(p.string("connection"));
        String functionName = p.requiredString("functionName");
        InvocationType type = p.string("invocationType") != null
                ? InvocationType.parse(p.string("invocationType"))
                : InvocationType.REQUEST_RESPONSE;
        FunctionErrorMode errorMode = functionErrorMode(p);
        InvokeCall call = new InvokeCall(
                functionName,
                p.string("qualifier"),
                type,
                payloadBytes(p.raw("payload")),
                p.string("clientContext"),
                p.bool("logTail", false));

        InvokeResult result = connection.invoke(call);

        int limit = registry.stringVariableLimit();
        String payloadText = result.payload().length == 0 ? null : new String(result.payload(), StandardCharsets.UTF_8);
        String errorType = null;
        String errorMessage = null;
        if (result.functionError() != null) {
            errorType = payloadText == null ? null : Json.stringField(payloadText, "errorType");
            errorMessage = payloadText == null ? null : Json.stringField(payloadText, "errorMessage");
            if (errorMode != FunctionErrorMode.RESULT) {
                String message = Text.cut(
                        "Function '" + functionName + "' failed (" + result.functionError() + "): "
                                + (errorMessage != null
                                        ? errorMessage
                                        : payloadText != null ? payloadText : "no details"),
                        limit);
                boolean bpmnError = errorMode == FunctionErrorMode.BPMN_ERROR
                        || errorMode == FunctionErrorMode.HANDLED_AS_BPMN_ERROR
                                && HANDLED.equals(result.functionError());
                if (!bpmnError) {
                    throw new LambdaConnectorException(message);
                }
                throw new BpmnError(errorCode(errorType, limit), message);
            }
        }

        boolean overflow = payloadText != null && payloadText.length() > limit;
        Map<String, Object> out = new HashMap<>();
        out.put("functionName", functionName);
        out.put("invocationType", type.awsName());
        out.put("statusCode", result.statusCode());
        out.put("requestId", result.requestId());
        out.put("executedVersion", result.executedVersion());
        out.put("functionError", result.functionError());
        out.put("errorType", Text.cut(errorType, limit));
        out.put("errorMessage", Text.cut(errorMessage, limit));
        out.put("payload", overflow ? null : payloadText);
        out.put("payloadLength", result.payload().length);
        out.put("payloadOverflow", overflow);
        out.put("payloadBytes", result.payload());
        out.put("logTail", result.logTail());
        return out;
    }

    /**
     * The BPMN error code: the function's {@code errorType}, or {@link #DEFAULT_ERROR_CODE} when it is
     * absent, blank or longer than the string variable limit (an error code can be stored as a
     * variable, and a function can return any text as its type).
     */
    private static String errorCode(String errorType, int limit) {
        if (errorType == null || errorType.isBlank() || errorType.length() > limit) {
            return DEFAULT_ERROR_CODE;
        }
        return errorType;
    }

    private static FunctionErrorMode functionErrorMode(Params p) {
        String mode = p.string("onFunctionError");
        if (mode == null) {
            return FunctionErrorMode.HANDLED_AS_BPMN_ERROR;
        }
        return switch (mode.trim().toLowerCase(Locale.ROOT)) {
            case "default" -> FunctionErrorMode.HANDLED_AS_BPMN_ERROR;
            case "bpmnerror", "bpmn-error", "bpmn_error" -> FunctionErrorMode.BPMN_ERROR;
            case "result" -> FunctionErrorMode.RESULT;
            case "fail" -> FunctionErrorMode.FAIL;
            default ->
                throw new LambdaConnectorException(
                        ID + ": parameter 'onFunctionError' must be default, bpmnError, fail or result, was '" + mode
                                + "'");
        };
    }

    private enum FunctionErrorMode {
        /** The default: a {@code Handled} function error is a BPMN error, anything else fails the job. */
        HANDLED_AS_BPMN_ERROR,
        BPMN_ERROR,
        FAIL,
        RESULT
    }

    /** Converts a payload parameter: text and bytes as they are, maps, lists, arrays, numbers and booleans as JSON. */
    static byte[] payloadBytes(Object payload) {
        if (payload == null) {
            return null;
        }
        if (payload instanceof byte[] bytes) {
            return bytes;
        }
        if (payload instanceof CharSequence text) {
            return text.toString().getBytes(StandardCharsets.UTF_8);
        }
        if (payload instanceof FileValue file) {
            try (InputStream in = file.getValue()) {
                return in.readAllBytes();
            } catch (IOException e) {
                throw new LambdaConnectorException(ID + ": cannot read the payload file: " + e.getMessage(), e);
            }
        }
        if (payload instanceof Map<?, ?>
                || payload instanceof Collection<?>
                || payload.getClass().isArray()
                || payload instanceof Number
                || payload instanceof Boolean) {
            return Json.write(payload).getBytes(StandardCharsets.UTF_8);
        }
        throw new LambdaConnectorException(ID + ": parameter 'payload' must be text, bytes, a file, a map, a list,"
                + " an array, a number or a boolean, was " + payload.getClass().getName());
    }
}
