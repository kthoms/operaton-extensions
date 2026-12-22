/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.util.List;
import javax.script.ScriptEngine;
import org.thymeleaf.templatemode.TemplateMode;

/**
 * {@link javax.script.ScriptEngineFactory} of Thymeleaf in the template mode {@code TEXT}, registered under the names
 * {@code thymeleaf} and {@code Thymeleaf}. The HTML mode is {@link ThymeleafHtmlScriptEngineFactory}.
 */
public class ThymeleafScriptEngineFactory extends TemplateScriptEngineFactory {

    public static final String NAME = "thymeleaf";

    public ThymeleafScriptEngineFactory() {
        this(NAME, List.of(NAME, "Thymeleaf"), List.of("thtxt"));
    }

    ThymeleafScriptEngineFactory(String name, List<String> names, List<String> extensions) {
        super(name, names, extensions, org.thymeleaf.TemplateEngine.class);
    }

    /** The template mode of the engines this factory creates. */
    TemplateMode templateMode() {
        return TemplateMode.TEXT;
    }

    /** Thymeleaf calls a method in an expression: {@code [[${object.method(args)}]]}. */
    @Override
    public String getMethodCallSyntax(String object, String method, String... args) {
        return "[[${" + object + "." + method + "(" + String.join(", ", args) + ")}]]";
    }

    @Override
    public ScriptEngine getScriptEngine() {
        return new ThymeleafScriptEngine(this, templateMode());
    }
}
