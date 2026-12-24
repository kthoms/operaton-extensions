/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.delegate;

import io.github.kthoms.operaton.connector.docusign.DocusignClient;
import io.github.kthoms.operaton.connector.docusign.DocusignException;
import io.github.kthoms.operaton.connector.docusign.DocusignPlugin;
import io.github.kthoms.operaton.connector.docusign.internal.LongText;
import java.util.Locale;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Base of the DocuSign delegates. Parameters are read from the service task's <em>input parameters</em> ({@code
 * operaton:inputOutput}), which the engine makes local variables of the task; results are written as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code docusign}: {@code docusignEnvelopeId}, {@code
 * docusignStatus}, ...). Every text from DocuSign is stored through {@link LongText}: a text longer than {@code
 * string-variable-limit} becomes a JSON object value instead of failing at flush time. A failure fails the job: the engine retries it and raises an incident when the retries are
 * used up; a retry never creates a second envelope.
 */
public abstract class AbstractDocusignDelegate implements JavaDelegate {

    /** The default result prefix. */
    public static final String DEFAULT_PREFIX = "docusign";

    private final DocusignClient client;

    /** Finds the client through the engine that runs the task. */
    protected AbstractDocusignDelegate() {
        this(null);
    }

    /** Uses the given client (tests, or an application that wires its own). */
    protected AbstractDocusignDelegate(DocusignClient client) {
        this.client = client;
    }

    @Override
    public final void execute(DelegateExecution execution) {
        Params.rejectForbidden(execution);
        DocusignClient c = client != null ? client : DocusignPlugin.current().client();
        run(c, execution);
    }

    /** Runs the operation. */
    protected abstract void run(DocusignClient client, DelegateExecution execution);

    /** The text of an input parameter, or {@code null} when it is not set or blank. */
    protected static String text(DelegateExecution execution, String name) {
        Object value = execution.getVariableLocal(name);
        return value == null || value.toString().isBlank() ? null : value.toString();
    }

    /** The text of a mandatory input parameter. */
    protected static String required(DelegateExecution execution, String name) {
        String value = text(execution, name);
        if (value == null) {
            throw new DocusignException("docusign: input parameter '" + name + "' is required");
        }
        return value;
    }

    /** A boolean input parameter ({@code true}/{@code false}), or {@code null} when it is not set. */
    protected static Boolean flag(DelegateExecution execution, String name) {
        Object value = execution.getVariableLocal(name);
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if (text.equals("true") || text.equals("false")) {
            return Boolean.valueOf(text);
        }
        throw new DocusignException("docusign: input parameter '" + name + "' must be true or false");
    }

    /**
     * Stores a DocuSign text as the result {@code name}: a string up to {@code string-variable-limit}, a JSON object
     * value (Spin JSON needed) above it.
     */
    protected static void storeText(DocusignClient client, DelegateExecution execution, String name, String text) {
        execution.setVariable(
                resultName(execution, name),
                LongText.textValue(text, client.stringVariableLimit(), Context.getProcessEngineConfiguration()));
    }

    /** The variable name of a result: the prefix (parameter {@code resultPrefix}) plus the capitalised name. */
    protected static String resultName(DelegateExecution execution, String name) {
        String prefix = text(execution, "resultPrefix");
        return (prefix == null ? DEFAULT_PREFIX : prefix)
                + name.substring(0, 1).toUpperCase(Locale.ROOT)
                + name.substring(1);
    }
}
