/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.Objects;
import javax.script.AbstractScriptEngine;
import javax.script.Bindings;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;
import javax.script.ScriptException;
import javax.script.SimpleBindings;

/**
 * A JSR 223 script engine that renders its "script" as a template. The engine scope bindings (for a script task, an
 * input/output parameter or a connector input: the process variables, {@code execution} and the engine's beans) are
 * the template context; the result of {@link #eval} is the rendered text, a {@link String}.
 *
 * <p>An engine instance is shared by every thread of the job executor and the application threads: implementations
 * keep no state per evaluation. Every failure (a syntax error in the template, a failing expression, a missing
 * variable where the language demands one) ends in a {@link ScriptException} with the cause attached; nothing is
 * rendered as an empty string in place of an error.
 */
public abstract class TemplateScriptEngine extends AbstractScriptEngine {

    private static final String UNNAMED_TEMPLATE = "template";

    private final ScriptEngineFactory factory;

    protected TemplateScriptEngine(ScriptEngineFactory factory) {
        this.factory = Objects.requireNonNull(factory, "template-engines: factory must not be null");
    }

    /**
     * Renders {@code template} with {@code variables} as context.
     *
     * @param template the template text; the implementation reads it to the end
     * @param variables the context; where the library allows it, read it by name when the template asks (a process
     *     variable is deserialized when it is read) instead of copying it
     * @param name the name of the template for the library's messages: the script's file name or {@code template}
     * @return the rendered text
     * @throws IOException when the template cannot be read
     * @throws RuntimeException the library's failure, wrapped by the caller into a {@link ScriptException}
     */
    protected abstract String render(Reader template, Bindings variables, String name) throws IOException;

    @Override
    public final Object eval(String script, ScriptContext context) throws ScriptException {
        Objects.requireNonNull(script, "template-engines: the script must not be null");
        return eval(new StringReader(script), context);
    }

    @Override
    public final Object eval(Reader script, ScriptContext context) throws ScriptException {
        Objects.requireNonNull(script, "template-engines: the script must not be null");
        Bindings variables = context.getBindings(ScriptContext.ENGINE_SCOPE);
        if (variables == null) {
            throw new ScriptException(factory.getEngineName() + ": the script context has no engine scope bindings");
        }
        String name = templateName(context);
        try {
            return render(script, variables, name == null ? UNNAMED_TEMPLATE : name);
        } catch (IOException | RuntimeException e) {
            ScriptException failure = new ScriptException(failureMessage(name, e));
            failure.initCause(e);
            throw failure;
        }
    }

    /**
     * The message of a failed evaluation: the language, the template's name when the caller gave one, and the type of
     * the library's exception and of its root cause. It never carries the library's own text: a library quotes the
     * template (Thymeleaf puts the whole template into its messages) and, for an expression that fails on an object,
     * that object (OGNL reports {@code Method "x" failed for object <value>}, a number conversion reports the string
     * it could not convert), and a process variable can be a secret. This message ends up in the exception of the
     * command, in the log and in the message of an incident, so it stays free of both. The library's text is in the
     * cause, and so in the stack trace of the failure, where a template author finds the line and the reason.
     */
    private String failureMessage(String name, Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        StringBuilder message = new StringBuilder(factory.getEngineName()).append(" template");
        if (name != null) {
            message.append(" '").append(name).append('\'');
        }
        message.append(" failed: ").append(failure.getClass().getSimpleName());
        if (root != failure) {
            message.append(" caused by ").append(root.getClass().getSimpleName());
        }
        return message.append("; the cause has the library's message").toString();
    }

    @Override
    public Bindings createBindings() {
        return new SimpleBindings();
    }

    @Override
    public ScriptEngineFactory getFactory() {
        return factory;
    }

    /** The {@link ScriptEngine#FILENAME} of the context, or {@code null}: the process engine does not set it. */
    private static String templateName(ScriptContext context) {
        Object filename = context.getAttribute(ScriptEngine.FILENAME);
        return filename == null ? null : filename.toString();
    }
}
