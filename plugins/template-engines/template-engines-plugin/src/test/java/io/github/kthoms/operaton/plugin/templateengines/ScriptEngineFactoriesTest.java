/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineFactory;
import javax.script.ScriptEngineManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What the engine's {@code ScriptEngineManager} sees of the factories: names, extensions, parameters. */
class ScriptEngineFactoriesTest {

    private final ScriptEngineManager manager = new ScriptEngineManager();

    @ParameterizedTest
    @CsvSource({
        "mustache, mustache, mustache, MustacheScriptEngine",
        "Mustache, mustache, mustache, MustacheScriptEngine",
        "velocity, vm, velocity, VelocityScriptEngine",
        "Velocity, vm, velocity, VelocityScriptEngine",
        "thymeleaf, thtxt, thymeleaf, ThymeleafScriptEngine",
        "Thymeleaf, thtxt, thymeleaf, ThymeleafScriptEngine",
        "thymeleaf-html, thhtml, thymeleaf-html, ThymeleafScriptEngine",
    })
    void serviceLoaderFindsTheEngineByNameAndExtension(
            String name, String extension, String engineName, String engineClass) {
        ScriptEngine byName = manager.getEngineByName(name);
        ScriptEngine byExtension = manager.getEngineByExtension(extension);

        assertThat(byName).isNotNull();
        assertThat(byName.getClass().getSimpleName()).isEqualTo(engineClass);
        assertThat(byName.getFactory().getEngineName()).isEqualTo(engineName);
        assertThat(byExtension).isNotNull();
        assertThat(byExtension.getFactory().getEngineName()).isEqualTo(engineName);
    }

    @Test
    void everyFactoryDeclaresTheCapabilitiesTheProcessEngineReads() {
        List<ScriptEngineFactory> factories = manager.getEngineFactories().stream()
                .filter(factory -> factory instanceof TemplateScriptEngineFactory)
                .toList();

        assertThat(factories)
                .extracting(ScriptEngineFactory::getEngineName)
                .containsExactlyInAnyOrder("velocity", "mustache", "thymeleaf", "thymeleaf-html");
        for (ScriptEngineFactory factory : factories) {
            // a non-null THREADING makes the process engine cache the engine and bind process variables through its
            // bindings
            assertThat(factory.getParameter("THREADING")).isEqualTo("MULTITHREADED");
            assertThat(factory.getParameter(ScriptEngine.NAME)).isEqualTo(factory.getEngineName());
            assertThat(factory.getParameter(ScriptEngine.LANGUAGE)).isEqualTo(factory.getEngineName());
            assertThat(factory.getParameter(ScriptEngine.ENGINE)).isEqualTo(factory.getEngineName());
            assertThat(factory.getParameter(ScriptEngine.ENGINE_VERSION)).isEqualTo(factory.getEngineVersion());
            assertThat(factory.getParameter(ScriptEngine.LANGUAGE_VERSION)).isEqualTo(factory.getLanguageVersion());
            assertThat(factory.getParameter("no-such-parameter")).isNull();
            assertThat(factory.getEngineVersion()).matches("\\d+\\.\\d+.*");
            assertThat(factory.getMimeTypes()).isEmpty();
            assertThat(factory.getOutputStatement("hello")).isEqualTo("hello");
            assertThat(factory.getProgram("a", "b")).isEqualTo("a\nb");
        }
    }

    @Test
    void engineVersionIsTheVersionOfTheLibraryJar() {
        // no number is hard-coded: a Dependabot bump of a library must not fail this test
        assertThat(new VelocityScriptEngineFactory().getEngineVersion()).matches("\\d+\\.\\d+.*");
        assertThat(new MustacheScriptEngineFactory().getEngineVersion()).matches("\\d+\\.\\d+.*");
        assertThat(new ThymeleafScriptEngineFactory().getEngineVersion()).matches("\\d+\\.\\d+.*");
    }

    @Test
    void aJarWithoutAVersionIsAnErrorNotAMadeUpVersion() {
        // a class of the JDK: its package has no Implementation-Version, as a repackaged library jar has none
        assertThatThrownBy(() -> LibraryVersion.of(java.util.List.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("java.util.List")
                .hasMessageContaining("declares no Implementation-Version");
    }

    @Test
    void aNullParameterKeyIsRejectedWithAMessage() {
        assertThatThrownBy(() -> new MustacheScriptEngineFactory().getParameter(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("key must not be null");
    }

    @Test
    void methodCallSyntaxIsTheSyntaxOfTheLanguage() {
        assertThat(new VelocityScriptEngineFactory().getMethodCallSyntax("order", "total", "1", "2"))
                .isEqualTo("$order.total(1, 2)");
        assertThat(new MustacheScriptEngineFactory().getMethodCallSyntax("order", "total"))
                .isEqualTo("{{order.total}}");
        assertThat(new ThymeleafScriptEngineFactory().getMethodCallSyntax("order", "total", "1"))
                .isEqualTo("[[${order.total(1)}]]");
        assertThatThrownBy(() -> new MustacheScriptEngineFactory().getMethodCallSyntax("order", "total", "1"))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("mustache cannot pass arguments");
    }

    @Test
    void evaluationWithoutBindingsFailsInsteadOfRenderingNothing() {
        ScriptEngine engine = new MustacheScriptEngineFactory().getScriptEngine();
        javax.script.ScriptContext context = new javax.script.SimpleScriptContext() {
            @Override
            public javax.script.Bindings getBindings(int scope) {
                return null;
            }
        };

        assertThatThrownBy(() -> engine.eval("{{x}}", context))
                .isInstanceOf(javax.script.ScriptException.class)
                .hasMessageContaining("no engine scope bindings");
    }
}
