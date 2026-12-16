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
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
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

    /** Lambda's quota for the response of a synchronous invocation, in bytes (6 MB); a character is at least a byte. */
    static final long MAX_SYNC_RESPONSE_BYTES = 6L * 1024 * 1024;

    /** The longest request id assumed; Lambda sends a UUID of 36 characters and documents no maximum. */
    static final int REQUEST_ID_BOUND = 64;

    /**
     * The longest {@code executedVersion} (header {@code X-Amz-Executed-Version}): Lambda documents it with a length
     * of 1 to 1024 and the pattern {@code $LATEST|[0-9]+}
     * (https://docs.aws.amazon.com/lambda/latest/api/API_Invoke.html). Lambda documents a version for synchronous
     * calls, but the result copies whatever header an asynchronous answer carries, so it counts for both types.
     */
    static final int EXECUTED_VERSION_BOUND = 1024;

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

    /**
     * The connector path: the texts of the result are returned as they are and reach variables only through the
     * modeller's output mapping.
     */
    public static Map<String, Object> execute(LambdaRegistry registry, Map<String, Object> parameters) {
        return run(registry, parameters, null);
    }

    /**
     * The delegate path: the result is stored as variables by the caller through {@link LongText}. A call that may
     * produce text longer than the registry's {@code string-variable-limit} is refused before the call when the
     * engine cannot store such text (see {@link #resultTextBound}), because a failure to store the result after the
     * function ran would make every job retry invoke it again.
     */
    public static Map<String, Object> executeForVariables(
            LambdaRegistry registry, Map<String, Object> parameters, ProcessEngineConfigurationImpl configuration) {
        if (configuration == null) {
            throw new LambdaConnectorException(
                    ID + ": cannot store the result as variables: no process engine" + " configuration is active");
        }
        return run(registry, parameters, configuration);
    }

    /**
     * The length of the longest text an invocation of this type can add to the result: a synchronous response is at
     * most 6 MB (Lambda's invocation payload quota, https://docs.aws.amazon.com/lambda/latest/dg/gettingstarted-limits.html),
     * which is more than any {@code string-variable-limit}; an asynchronous one has no payload, log or error text,
     * only the request id (a UUID of 36 characters, assumed at most {@value #REQUEST_ID_BOUND}), the function name,
     * the type and the {@code executedVersion} a header of the answer may carry (documented up to
     * {@value #EXECUTED_VERSION_BOUND} characters, in practice {@code $LATEST} or digits).
     */
    static long resultTextBound(InvocationType type, String functionName) {
        return type == InvocationType.EVENT
                ? Math.max(Math.max(REQUEST_ID_BOUND, EXECUTED_VERSION_BOUND), functionName.length())
                : MAX_SYNC_RESPONSE_BYTES;
    }

    private static Map<String, Object> run(
            LambdaRegistry registry, Map<String, Object> parameters, ProcessEngineConfigurationImpl configuration) {
        Params p = new Params(ID, parameters);
        p.rejectUnknown(PARAMETER_NAMES);
        LambdaConnection connection = registry.connection(p.string("connection"));
        String functionName = p.requiredString("functionName");
        InvocationType type = p.string("invocationType") != null
                ? InvocationType.parse(p.string("invocationType"))
                : InvocationType.REQUEST_RESPONSE;
        FunctionErrorMode errorMode = functionErrorMode(p);
        int limit = registry.stringVariableLimit();
        if (configuration != null) {
            long bound = resultTextBound(type, functionName);
            if (bound > limit) {
                LongText.requireStorable(
                        configuration,
                        "invoke " + functionName,
                        "its result can hold a text of up to " + bound + " characters ("
                                + (type == InvocationType.EVENT
                                        ? "the request id, the executed version and the function name"
                                        : "a synchronous response is at most 6 MB")
                                + "), more than the string-variable-limit of " + limit,
                        (int) Math.min(bound, Integer.MAX_VALUE));
            }
        }
        InvokeCall call = new InvokeCall(
                functionName,
                p.string("qualifier"),
                type,
                payloadBytes(p.raw("payload")),
                p.string("clientContext"),
                p.bool("logTail", false));

        InvokeResult result = connection.invoke(call);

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

        Map<String, Object> out = new HashMap<>();
        out.put("functionName", functionName);
        out.put("invocationType", type.awsName());
        out.put("statusCode", result.statusCode());
        out.put("requestId", result.requestId());
        out.put("executedVersion", result.executedVersion());
        out.put("functionError", result.functionError());
        out.put("errorType", errorType);
        out.put("errorMessage", errorMessage);
        out.put("payload", payloadText);
        out.put("payloadLength", result.payload().length);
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
