/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** One template language with the order confirmation written in it and the exact text it must render. */
enum TemplateCase {
    MUSTACHE("mustache", "mustache", "Dear Alice,\norder 4711 contains:\n- Keyboard\n- Mouse\nThank you!"),
    VELOCITY("velocity", "vm", "Dear Alice,\norder 4711 contains:\n- Keyboard\n- Mouse\nThank you!"),
    THYMELEAF("thymeleaf", "thtxt", "Dear Alice,\norder 4711 contains:\n- Keyboard\n- Mouse\nThank you!"),
    THYMELEAF_HTML(
            "thymeleaf-html",
            "thhtml",
            "<p>Dear <span>Alice</span>,</p>\n<p>Your order <b>4711</b> contains:</p>\n<ul>\n"
                    + "<li>Keyboard</li>\n<li>Mouse</li>\n</ul>\n");

    final String language;
    final String extension;
    final String expected;

    TemplateCase(String language, String extension, String expected) {
        this.language = language;
        this.extension = extension;
        this.expected = expected;
    }

    /** Class path location of the order confirmation template, the {@code classpath://} resource of the tests. */
    String resourcePath() {
        return "templates/order-confirmation." + extension;
    }

    /** The template text, the inline script of the tests. */
    String templateText() {
        try (InputStream in = TemplateCase.class.getClassLoader().getResourceAsStream(resourcePath())) {
            if (in == null) {
                throw new IllegalStateException("test resource missing: " + resourcePath());
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read test resource " + resourcePath(), e);
        }
    }

    @Override
    public String toString() {
        return language;
    }
}
