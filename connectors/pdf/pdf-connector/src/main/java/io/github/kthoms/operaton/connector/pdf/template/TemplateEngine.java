/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.template;

import com.samskivert.mustache.BasicCollector;
import com.samskivert.mustache.Mustache;
import io.github.kthoms.operaton.connector.pdf.document.PdfOperationException;
import java.io.IOException;
import java.io.Writer;
import java.lang.reflect.Array;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Renders Mustache templates (JMustache, BSD-2-Clause) over process data. Templates are logic-less and the data is
 * restricted to maps, lists and scalars, so a template, which may come from a process variable, cannot call code:
 * there is no method or field access on arbitrary objects (the collector resolves names in maps only). Values are
 * HTML-escaped unless the template uses a triple mustache. A missing variable, a missing section value, a null value
 * and an unsupported value type fail the rendering. Partials, parent templates and lambdas are not supported: a
 * template that uses a partial fails when it is compiled. Thread-safe: the compiler and compiled templates are immutable.
 */
public final class TemplateEngine {

    private static final Mustache.Compiler COMPILER = Mustache.compiler()
            .escapeHTML(true)
            .strictSections(true)
            .withLoader(name -> {
                throw new PdfOperationException("Invalid template: partials are not supported: " + name);
            })
            .withCollector(new MapOnlyCollector())
            .withFormatter(TemplateEngine::format);

    /** The deepest nesting of maps and lists accepted as template data. */
    static final int MAX_DATA_DEPTH = 32;

    /** Map keys that are shown in data paths; any other key might be data (an e-mail address, an IBAN). */
    private static final java.util.regex.Pattern IDENTIFIER = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    private TemplateEngine() {}

    /**
     * Compiles a template.
     *
     * @throws PdfOperationException when the template is not valid Mustache
     */
    public static CompiledTemplate compile(String source) {
        com.samskivert.mustache.Template template;
        try {
            template = COMPILER.compile(source);
            template.visit(new PartialRejecter());
        } catch (PdfOperationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new PdfOperationException("Invalid template: " + e.getMessage(), e);
        }
        return new CompiledTemplate(template);
    }

    /** Fails on partials and parent templates, which JMustache would otherwise load lazily at render time. */
    private static final class PartialRejecter implements Mustache.Visitor {
        @Override
        public void visitText(String text) {
            // nothing to check
        }

        @Override
        public void visitVariable(String name) {
            // nothing to check
        }

        @Override
        public boolean visitInclude(String name) {
            throw new PdfOperationException("Invalid template: partials are not supported: " + name);
        }

        @Override
        public boolean visitParent(String name) {
            throw new PdfOperationException("Invalid template: partials are not supported: parent template " + name);
        }

        @Override
        public boolean visitSection(String name) {
            return true;
        }

        @Override
        public boolean visitInvertedSection(String name) {
            return true;
        }
    }

    /** A writer that fails once more than {@code limit} chars were written. */
    private static final class BoundedWriter extends Writer {
        private final StringBuilder out = new StringBuilder();
        private final int limit;

        BoundedWriter(int limit) {
            this.limit = limit;
        }

        @Override
        public void write(char[] buffer, int offset, int length) {
            if ((long) out.length() + length > limit) {
                throw new PdfOperationException(
                        "The rendered template is longer than the limit of %d characters (maxHtmlLength)"
                                .formatted(limit));
            }
            out.append(buffer, offset, length);
        }

        @Override
        public void flush() throws IOException {
            // in memory
        }

        @Override
        public void close() throws IOException {
            // in memory
        }

        @Override
        public String toString() {
            return out.toString();
        }
    }

    /** A compiled template; thread-safe. */
    public static final class CompiledTemplate {
        private final com.samskivert.mustache.Template template;

        private CompiledTemplate(com.samskivert.mustache.Template template) {
            this.template = template;
        }

        /**
         * Renders the template.
         *
         * @param maxChars the longest accepted output in characters
         * @throws PdfOperationException for a variable the data does not provide, a value of an unsupported type or an
         *     output longer than {@code maxChars}
         */
        public String render(Map<String, ?> data, int maxChars) {
            Object context = sanitize("data", data, 0);
            BoundedWriter out = new BoundedWriter(maxChars);
            try {
                template.execute(context, out);
            } catch (PdfOperationException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new PdfOperationException("Rendering the template failed: " + e.getMessage(), e);
            }
            return out.toString();
        }
    }

    /**
     * Converts data to plain maps, lists and scalars.
     *
     * @throws PdfOperationException for a value of another type; the message names its path
     */
    static Object sanitize(String path, Object value, int depth) {
        if (value == null
                || value instanceof CharSequence
                || value instanceof Number
                || value instanceof Boolean
                || value instanceof Character
                || value instanceof Date
                || value instanceof TemporalAccessor) {
            return value;
        }
        if (depth >= MAX_DATA_DEPTH) {
            throw new PdfOperationException(
                    "Template data '%s' is nested deeper than %d levels".formatted(path, MAX_DATA_DEPTH));
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            int position = 0;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new PdfOperationException(
                            "Template data '%s' has a key that is not a string".formatted(path));
                }
                String segment = IDENTIFIER.matcher(key).matches() ? "." + key : "[key-" + position + "]";
                position++;
                copy.put(key, sanitize(path + segment, entry.getValue(), depth + 1));
            }
            return copy;
        }
        if (value instanceof Iterable<?> iterable) {
            List<Object> copy = new ArrayList<>();
            int index = 0;
            for (Object element : iterable) {
                copy.add(sanitize(path + "[" + index++ + "]", element, depth + 1));
            }
            return copy;
        }
        if (value.getClass().isArray() && !value.getClass().getComponentType().isPrimitive()) {
            List<Object> copy = new ArrayList<>();
            for (int i = 0; i < Array.getLength(value); i++) {
                copy.add(sanitize(path + "[" + i + "]", Array.get(value, i), depth + 1));
            }
            return copy;
        }
        throw new PdfOperationException(
                "Template data '%s' has the unsupported type %s: use maps, lists, strings, numbers, booleans and dates"
                        .formatted(path, value.getClass().getName()));
    }

    private static String format(Object value) {
        if (value instanceof Date date) {
            return DateTimeFormatter.ISO_INSTANT.format(date.toInstant());
        }
        return String.valueOf(value);
    }

    /** Resolves names in maps (and indexes in lists) only; never through reflection. Thread-safe. */
    private static final class MapOnlyCollector extends BasicCollector {
        @Override
        public <K, V> Map<K, V> createFetcherCache() {
            return new ConcurrentHashMap<>();
        }
    }
}
