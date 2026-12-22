/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import java.util.List;
import org.thymeleaf.templatemode.TemplateMode;

/**
 * {@link javax.script.ScriptEngineFactory} of Thymeleaf in the template mode {@code HTML}, registered under the name
 * {@code thymeleaf-html}: natural templates with {@code th:} attributes, for an HTML e-mail body for example.
 */
public class ThymeleafHtmlScriptEngineFactory extends ThymeleafScriptEngineFactory {

    public static final String HTML_NAME = "thymeleaf-html";

    public ThymeleafHtmlScriptEngineFactory() {
        super(HTML_NAME, List.of(HTML_NAME, "Thymeleaf-HTML"), List.of("thhtml"));
    }

    @Override
    TemplateMode templateMode() {
        return TemplateMode.HTML;
    }
}
