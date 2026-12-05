/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.template;

import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Named templates, loaded and compiled when the registry is created so that a missing file or an invalid template
 * fails at startup. A location is {@code classpath:<resource>} or a file path. Immutable and thread-safe.
 */
public final class TemplateRegistry {

    private static final String CLASSPATH_PREFIX = "classpath:";
    private static final TemplateRegistry EMPTY = new TemplateRegistry(Map.of());

    private final Map<String, TemplateEngine.CompiledTemplate> templates;

    private TemplateRegistry(Map<String, TemplateEngine.CompiledTemplate> templates) {
        this.templates = templates;
    }

    /** A registry without templates. */
    public static TemplateRegistry empty() {
        return EMPTY;
    }

    /**
     * Loads and compiles the templates.
     *
     * @param locations template name to location ({@code classpath:<resource>} or a file path)
     * @throws IllegalArgumentException when a name is blank or a template cannot be read or compiled
     */
    public static TemplateRegistry load(Map<String, String> locations) {
        Map<String, TemplateEngine.CompiledTemplate> compiled = new LinkedHashMap<>();
        locations.forEach((name, location) -> {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("A template name must not be blank");
            }
            if (location == null || location.isBlank()) {
                throw new IllegalArgumentException("Template '%s' has no location".formatted(name));
            }
            try {
                compiled.put(name, TemplateEngine.compile(read(location)));
            } catch (IOException | PdfOperationException e) {
                throw new IllegalArgumentException(
                        "Template '%s' (%s) cannot be loaded: %s".formatted(name, location, e.getMessage()), e);
            }
        });
        return new TemplateRegistry(Map.copyOf(compiled));
    }

    /** The configured template names. */
    public Set<String> names() {
        return templates.keySet();
    }

    /**
     * The template of a name.
     *
     * @throws PdfOperationException for an unknown name
     */
    public TemplateEngine.CompiledTemplate get(String name) {
        TemplateEngine.CompiledTemplate template = templates.get(name);
        if (template == null) {
            throw new PdfOperationException("Unknown template; configured templates: %s".formatted(templates.keySet()));
        }
        return template;
    }

    private static String read(String location) throws IOException {
        if (location.startsWith(CLASSPATH_PREFIX)) {
            String resource = location.substring(CLASSPATH_PREFIX.length());
            InputStream found = open(resource);
            if (found == null) {
                throw new IOException("class path resource '%s' not found".formatted(resource));
            }
            try (InputStream in = found) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        return Files.readString(Path.of(location), StandardCharsets.UTF_8);
    }

    private static InputStream open(String resource) {
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        InputStream in = loader == null ? null : loader.getResourceAsStream(resource);
        return in != null ? in : TemplateRegistry.class.getClassLoader().getResourceAsStream(resource);
    }
}
