/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.script.Bindings;
import javax.script.ScriptEngineFactory;
import org.thymeleaf.IEngineConfiguration;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.EngineContext;
import org.thymeleaf.context.IContext;
import org.thymeleaf.context.IEngineContext;
import org.thymeleaf.context.IEngineContextFactory;
import org.thymeleaf.engine.TemplateData;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.StringTemplateResolver;

/**
 * JSR 223 script engine for Thymeleaf ({@code scriptFormat="thymeleaf"} renders in the template mode {@code TEXT},
 * {@code "thymeleaf-html"} in {@code HTML}).
 *
 * <p>The script text is the template, resolved by a string template resolver that does not cache: the cache would be
 * keyed by the whole text. The locale is {@link Locale#ROOT}, or the value of a variable named {@code locale} when it
 * is a {@link Locale}, so that the output of a number or date format does not depend on the machine's default.
 */
public class ThymeleafScriptEngine extends TemplateScriptEngine {

    private final TemplateMode templateMode;
    private volatile TemplateEngine templateEngine;

    public ThymeleafScriptEngine() {
        this(new ThymeleafScriptEngineFactory(), TemplateMode.TEXT);
    }

    public ThymeleafScriptEngine(ScriptEngineFactory scriptEngineFactory, TemplateMode templateMode) {
        super(scriptEngineFactory);
        this.templateMode = Objects.requireNonNull(templateMode, "template-engines: templateMode");
    }

    @Override
    protected String render(Reader template, Bindings variables, String name) throws IOException {
        StringWriter text = new StringWriter();
        template.transferTo(text);
        return templateEngine().process(text.toString(), new BindingsContext(variables));
    }

    /** Initialised on first use, so that a failure surfaces from the evaluation that needs it. */
    private TemplateEngine templateEngine() {
        TemplateEngine engine = templateEngine;
        if (engine == null) {
            synchronized (this) {
                engine = templateEngine;
                if (engine == null) {
                    StringTemplateResolver resolver = new StringTemplateResolver();
                    resolver.setTemplateMode(templateMode);
                    resolver.setCacheable(false);
                    engine = new TemplateEngine();
                    engine.setTemplateResolver(resolver);
                    engine.setEngineContextFactory(new BindingsEngineContextFactory());
                    templateEngine = engine;
                }
            }
        }
        return engine;
    }

    /**
     * The bindings as the Thymeleaf context. Only {@link BindingsEngineContextFactory} reads it, by name, when the
     * template asks.
     */
    private static final class BindingsContext implements IContext {

        private final Bindings variables;

        BindingsContext(Bindings variables) {
            this.variables = variables;
        }

        Bindings variables() {
            return variables;
        }

        @Override
        public Locale getLocale() {
            return variables.get("locale") instanceof Locale locale ? locale : Locale.ROOT;
        }

        @Override
        public boolean containsVariable(String name) {
            return variables.containsKey(name);
        }

        @Override
        public Set<String> getVariableNames() {
            return new HashSet<>(variables.keySet());
        }

        @Override
        public Object getVariable(String name) {
            return variables.get(name);
        }
    }

    /**
     * The standard factory copies every variable name and value of the context into the engine context when a
     * rendering starts. For the bindings of a process scope that deserializes every process variable, so one variable
     * that cannot be deserialized would fail every template. This factory hands out an engine context that starts
     * empty (it holds only what the template itself defines, {@code th:with}, {@code th:each}) and falls back to the
     * bindings by name, so that a variable is read only when the template asks for it.
     */
    private static final class BindingsEngineContextFactory implements IEngineContextFactory {

        @Override
        public IEngineContext createEngineContext(
                IEngineConfiguration configuration,
                TemplateData templateData,
                Map<String, Object> templateResolutionAttributes,
                IContext context) {
            if (!(context instanceof BindingsContext bindings)) {
                throw new IllegalArgumentException("template-engines: the context of a Thymeleaf rendering must be the "
                        + "bindings of the script, not "
                        + (context == null ? "null" : context.getClass().getName()));
            }
            return new BindingsEngineContext(
                    configuration,
                    templateData,
                    templateResolutionAttributes,
                    bindings.getLocale(),
                    bindings.variables());
        }
    }

    /** An engine context whose own variables shadow the bindings, which are read by name and never copied. */
    private static final class BindingsEngineContext extends EngineContext {

        private final Bindings bindings;

        BindingsEngineContext(
                IEngineConfiguration configuration,
                TemplateData templateData,
                Map<String, Object> templateResolutionAttributes,
                Locale locale,
                Bindings bindings) {
            super(configuration, templateData, templateResolutionAttributes, locale, Map.of());
            this.bindings = bindings;
        }

        @Override
        public boolean containsVariable(String name) {
            return super.containsVariable(name) || bindings.containsKey(name);
        }

        @Override
        public Object getVariable(String name) {
            return super.containsVariable(name) ? super.getVariable(name) : bindings.get(name);
        }

        /** Reads every variable of the bindings: only a template that enumerates the variables gets here. */
        @Override
        public Set<String> getVariableNames() {
            Set<String> names = new HashSet<>(super.getVariableNames());
            names.addAll(bindings.keySet());
            return names;
        }
    }
}
