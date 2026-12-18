/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import com.github.mustachejava.DefaultMustacheFactory;
import com.github.mustachejava.resolver.ClasspathResolver;
import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import javax.script.Bindings;
import javax.script.ScriptEngineFactory;

/**
 * JSR 223 script engine for Mustache ({@code scriptFormat="mustache"}), on mustache.java.
 *
 * <p>Mustache semantics apply: {@code {{name}}} is HTML-escaped, {@code {{{name}}}} and {@code {{&name}}} are not,
 * and a name that is not bound renders as nothing (that is the Mustache specification, it is what makes
 * {@code {{^name}}} and {@code {{#name}}} work). A syntax error, an unclosed section for example, fails the
 * evaluation. Partials ({@code {{> footer}}}) are read from the class path as {@code footer.mustache}, and
 * from nowhere else: the default resolver of the library would also read the file system and URLs, which a template
 * must not reach, so the factory is built with the class path resolver alone.
 *
 * <p>A fresh mustache factory compiles every evaluation: the factory caches compiled templates by name, and the
 * name of a script (its file name, or {@code template}) does not identify its text.
 */
public class MustacheScriptEngine extends TemplateScriptEngine {

    public MustacheScriptEngine() {
        this(new MustacheScriptEngineFactory());
    }

    public MustacheScriptEngine(ScriptEngineFactory scriptEngineFactory) {
        super(scriptEngineFactory);
    }

    @Override
    protected String render(Reader template, Bindings variables, String name) throws IOException {
        StringWriter writer = new StringWriter();
        new DefaultMustacheFactory(new ClasspathResolver())
                .compile(template, partialExtension(name))
                .execute(writer, variables)
                .flush();
        return writer.toString();
    }

    /**
     * A partial inherits the file extension of the template that includes it, and a script may have none, so the
     * template is compiled under a name that ends in {@code .mustache}: {@code {{> footer}}} is {@code footer.mustache}.
     */
    private static String partialExtension(String name) {
        return name.endsWith(".mustache") ? name : name + ".mustache";
    }
}
