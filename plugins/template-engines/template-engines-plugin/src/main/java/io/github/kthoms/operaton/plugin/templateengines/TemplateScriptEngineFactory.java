/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.util.List;
import java.util.Objects;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;

/**
 * Base of the factories of the template engines: the metadata the {@code ScriptEngineManager} and the process engine
 * read. {@code THREADING} is {@code MULTITHREADED}: the process engine caches one engine per language and shares it
 * (and, because the value is not null, binds the process variables through its own bindings, which is what makes
 * the variables visible to the template).
 */
public abstract class TemplateScriptEngineFactory implements ScriptEngineFactory {

    private final String name;
    private final List<String> names;
    private final List<String> extensions;
    private final Class<?> libraryClass;

    protected TemplateScriptEngineFactory(
            String name, List<String> names, List<String> extensions, Class<?> libraryClass) {
        this.name = Objects.requireNonNull(name, "template-engines: name must not be null");
        this.names = List.copyOf(names);
        this.extensions = List.copyOf(extensions);
        this.libraryClass = Objects.requireNonNull(libraryClass, "template-engines: libraryClass must not be null");
    }

    @Override
    public String getEngineName() {
        return name;
    }

    /** The version of the template library on the class path. */
    @Override
    public String getEngineVersion() {
        return LibraryVersion.of(libraryClass);
    }

    @Override
    public List<String> getExtensions() {
        return extensions;
    }

    @Override
    public List<String> getMimeTypes() {
        return List.of();
    }

    @Override
    public List<String> getNames() {
        return names;
    }

    @Override
    public String getLanguageName() {
        return name;
    }

    @Override
    public String getLanguageVersion() {
        return getEngineVersion();
    }

    /** {@code null} for a key the JSR 223 specification does not define, as the specification demands. */
    @Override
    public Object getParameter(String key) {
        Objects.requireNonNull(key, "template-engines: key must not be null");
        return switch (key) {
            case ScriptEngine.NAME, ScriptEngine.LANGUAGE -> getLanguageName();
            case ScriptEngine.ENGINE -> getEngineName();
            case ScriptEngine.ENGINE_VERSION -> getEngineVersion();
            case ScriptEngine.LANGUAGE_VERSION -> getLanguageVersion();
            case "THREADING" -> "MULTITHREADED";
            default -> null;
        };
    }

    /** A template renders text: the statement that outputs {@code toDisplay} is the text itself. */
    @Override
    public String getOutputStatement(String toDisplay) {
        return Objects.requireNonNull(toDisplay, "template-engines: toDisplay must not be null");
    }

    @Override
    public String getProgram(String... statements) {
        return String.join("\n", statements);
    }
}
