/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.util.List;
import javax.script.ScriptEngine;

/** {@link javax.script.ScriptEngineFactory} of Mustache, registered under the names {@code mustache} and {@code Mustache}. */
public class MustacheScriptEngineFactory extends TemplateScriptEngineFactory {

    public static final String NAME = "mustache";

    public MustacheScriptEngineFactory() {
        super(
                NAME,
                List.of(NAME, "Mustache"),
                List.of("mustache"),
                com.github.mustachejava.DefaultMustacheFactory.class);
    }

    /** Mustache calls a method without arguments by naming it: {@code {{object.method}}}. */
    @Override
    public String getMethodCallSyntax(String object, String method, String... args) {
        if (args.length > 0) {
            throw new UnsupportedOperationException(
                    "mustache cannot pass arguments to a method: " + object + "." + method);
        }
        return "{{" + object + "." + method + "}}";
    }

    @Override
    public ScriptEngine getScriptEngine() {
        return new MustacheScriptEngine(this);
    }
}
