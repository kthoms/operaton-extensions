/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.internal;

import io.github.kthoms.operaton.connector.ssh.SshCommand;
import io.github.kthoms.operaton.connector.ssh.SshCommandFailedException;
import io.github.kthoms.operaton.connector.ssh.SshCommandResult;
import io.github.kthoms.operaton.connector.ssh.SshConnectorException;
import io.github.kthoms.operaton.connector.ssh.SshOutputTooLargeException;
import io.github.kthoms.operaton.connector.ssh.SshServer;
import io.github.kthoms.operaton.connector.ssh.SshServerRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * The {@code ssh-exec} operation, shared by the connector and the delegate: request parameters in,
 * response parameters out, and the decision what an unsuccessful exit code means. Not API; the
 * parameters and results are documented in the README.
 */
public final class SshExecAction {

    /** The connector id. */
    public static final String ID = "ssh-exec";

    /** The BPMN error code thrown with {@code onExitFailure=bpmn-error} when the call names none. */
    public static final String DEFAULT_ERROR_CODE = "SSH_COMMAND_FAILED";

    /** The parameters of the connector; the delegate adds {@code resultPrefix}. */
    public static final Set<String> PARAMETERS = Set.of(
            "server",
            "command",
            "arguments",
            "stdin",
            "timeout",
            "maxOutputBytes",
            "successExitCodes",
            "onExitFailure",
            "errorCode");

    /** What an exit code outside {@code successExitCodes} does. */
    public enum OnExitFailure {
        /** The call fails: the service task throws, a job retries and ends in an incident. */
        FAIL("fail"),
        /** A BPMN error with {@code errorCode} is thrown, for an error boundary event. */
        BPMN_ERROR("bpmn-error"),
        /** The result is returned like a success; the model decides with {@code exitCode} or {@code success}. */
        RETURN("return");

        private final String id;

        OnExitFailure(String id) {
            this.id = id;
        }

        static OnExitFailure of(String text) {
            if (text == null) {
                return FAIL;
            }
            for (OnExitFailure value : values()) {
                if (value.id.equals(text.trim().toLowerCase(Locale.ROOT))) {
                    return value;
                }
            }
            throw new SshConnectorException(
                    ID + ": parameter 'onExitFailure' must be fail, bpmn-error or return, was '" + text + "'");
        }
    }

    /**
     * The outcome of one call: the response parameters, and the failure to raise when the exit code
     * is not a success (unless {@code onExitFailure=return}), and the {@code string-variable-limit}
     * the delegate stores text variables with.
     */
    public record Outcome(Map<String, Object> result, RuntimeException failure, int stringVariableLimit) {

        /** Throws the {@link SshCommandFailedException} or {@link BpmnError} of an unsuccessful exit. */
        public void raiseIfUnsuccessful() {
            if (failure != null) {
                throw failure;
            }
        }
    }

    private SshExecAction() {}

    /** Runs the command against the registry of the current engine. */
    public static Outcome execute(Map<String, Object> parameters, boolean strict) {
        return execute(SshServerRegistry.current(), parameters, strict);
    }

    /**
     * Runs the command against {@code registry}; the server comes from the {@code server} parameter.
     *
     * @param strict refuse parameters this operation does not know (the connector, whose request has
     *     only the modelled input parameters); the delegate cannot, a task's local variables include
     *     for example the multi-instance loop variables. The connector's output reaches variables
     *     only through output mappings, which cannot convert long text, so its output cap is lowered
     *     to the {@code string-variable-limit}. The delegate converts, and without a JSON serializer
     *     in the engine it is refused before the command runs when the cap exceeds the limit.
     */
    public static Outcome execute(SshServerRegistry registry, Map<String, Object> parameters, boolean strict) {
        SshParams params = new SshParams(ID, parameters);
        params.rejectConnectionSettings();
        if (strict) {
            params.rejectUnknown(PARAMETERS);
        }
        String command = params.requiredString("command");
        List<String> arguments = params.arguments("arguments");
        List<Integer> successExitCodes = params.intList("successExitCodes");
        if (successExitCodes == null) {
            successExitCodes = List.of(0);
        }
        OnExitFailure onExitFailure = OnExitFailure.of(params.string("onExitFailure"));
        String errorCode = params.string("errorCode");
        if (errorCode != null && onExitFailure != OnExitFailure.BPMN_ERROR) {
            throw new SshConnectorException(
                    ID + ": parameter 'errorCode' is only used with onExitFailure=bpmn-error; set both or neither");
        }
        SshCommand sshCommand = new SshCommand(
                ShellQuoting.commandLine(command, arguments),
                params.bytes("stdin"),
                params.duration("timeout"),
                params.intValue("maxOutputBytes"));

        SshServer server = registry.server(params.string("server"));
        int limit = server.stringVariableLimit();
        int cap = server.outputCap(sshCommand.maxOutputBytes());
        boolean loweredToLimit = false;
        if (cap > limit) {
            if (strict) {
                if (sshCommand.maxOutputBytes() != null) {
                    // the call asked for this cap itself: lowering it silently would answer a different question
                    throw new SshConnectorException(ID + ": parameter 'maxOutputBytes' is " + cap
                            + ", more than the string-variable-limit of " + limit
                            + ": the connector's output reaches variables only through output mappings, which cannot"
                            + " store a longer text, so it caps its output at the limit. Use the delegate"
                            + " (sshExecDelegate) for more output, or lower maxOutputBytes to at most " + limit);
                }
                // only the server's default cap is lowered, as the README documents
                sshCommand = new SshCommand(sshCommand.commandLine(), sshCommand.stdin(), sshCommand.timeout(), limit);
                loweredToLimit = true;
            } else {
                LongText.requireStorable(
                        Context.getProcessEngineConfiguration(),
                        "the output cap is " + cap + " bytes (max-output-bytes), more than the " + limit
                                + " characters of the string-variable-limit, so stdout or stderr may need to be"
                                + " stored as a JSON object value");
            }
        }
        SshCommandResult r;
        try {
            r = server.execute(sshCommand);
        } catch (SshOutputTooLargeException e) {
            if (!loweredToLimit) {
                throw e;
            }
            throw new SshOutputTooLargeException(
                    "The command on SSH server '" + server.name() + "' wrote more than " + e.getLimit() + " bytes to "
                            + e.getStream() + "; the channel was closed. The connector caps its output at the"
                            + " string-variable-limit (" + limit + "), because output mappings cannot store a longer"
                            + " text: use the delegate (sshExecDelegate), which stores more, or make the command"
                            + " print less",
                    e.getStream(),
                    e.getLimit());
        }
        boolean success = successExitCodes.contains(r.exitCode());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("server", server.name());
        out.put("exitCode", r.exitCode());
        out.put("success", success);
        out.put("stdout", r.stdout());
        out.put("stderr", r.stderr());
        out.put("durationMillis", r.duration().toMillis());

        RuntimeException failure = null;
        if (!success) {
            String message = "The command on SSH server '" + server.name() + "' exited with code " + r.exitCode()
                    + " (success: " + successExitCodes + ")" + SshServer.stderrTail(r.stderr());
            failure = switch (onExitFailure) {
                case FAIL -> new SshCommandFailedException(message, r.exitCode());
                case BPMN_ERROR -> new BpmnError(errorCode != null ? errorCode : DEFAULT_ERROR_CODE, message);
                case RETURN -> null;
            };
        }
        return new Outcome(out, failure, limit);
    }
}
