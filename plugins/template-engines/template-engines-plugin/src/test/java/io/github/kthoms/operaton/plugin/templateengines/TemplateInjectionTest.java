/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.mustachejava.DefaultMustacheFactory;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;
import javax.script.SimpleBindings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a template author can reach from the host. The threat model of the extension: the author of a template is the
 * author of the BPMN model (as with a Groovy or JavaScript script task), so these checks are defence in depth against
 * a template reading files, fetching URLs or loading classes; the variable <em>values</em> are untrusted data and are
 * never evaluated as templates.
 */
class TemplateInjectionTest {

    private static ScriptEngine engine(String language) {
        ScriptEngine engine = new ScriptEngineManager().getEngineByName(language);
        assertThat(engine).as(language).isNotNull();
        return engine;
    }

    @Test
    void velocityCannotStartAProcessThroughReflection() {
        assertThatThrownBy(() -> engine("velocity")
                        .eval(
                                "$name.class.forName('java.lang.Runtime').getRuntime().exec('true')",
                                new SimpleBindings(Map.of("name", "x"))))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("does not contain method forName(java.lang.String)");
    }

    @Test
    void velocityCannotReadAFileOutsideTheClassPathWithParse() {
        assertThatThrownBy(() -> engine("velocity").eval("#parse(\"/etc/hosts\")", new SimpleBindings()))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("Unable to find resource '/etc/hosts'");
    }

    @Test
    void mustachePartialCannotTraverseOutOfTheClassPath() {
        assertThatThrownBy(() -> engine("mustache").eval("{{> ../../../../../../etc/hosts}}", new SimpleBindings()))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("not found");
    }

    /**
     * The default resolver of the library reads files below the working directory (and refuses the others), so the
     * file lives in {@code target/} of the module: it is not on the class path, and a template must not reach it.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"absolute", "relative"})
    void mustachePartialCannotReadAFileOfTheWorkingDirectory(String form) throws Exception {
        Path directory = Files.createDirectories(Path.of("target", "mustache-partial-test"));
        Path secret = directory.resolve("secret.mustache");
        Files.writeString(secret, "FILE-CONTENT", StandardCharsets.UTF_8);
        try {
            Path reference = form.equals("absolute") ? secret.toAbsolutePath() : secret;
            String partial = "{{> " + withoutExtension(reference) + "}}";

            // the library's default resolver reads the file: this is what the class path resolver rules out
            assertThat(compileWithTheLibrariesDefaultResolver(partial)).isEqualTo("FILE-CONTENT");
            assertThatThrownBy(() -> engine("mustache").eval(partial, new SimpleBindings()))
                    .isInstanceOf(ScriptException.class)
                    .hasStackTraceContaining("not found");
        } finally {
            Files.deleteIfExists(secret);
            Files.deleteIfExists(directory);
        }
    }

    @Test
    void mustachePartialCannotReadAFileByUrl(@TempDir Path directory) throws Exception {
        Path secret = directory.resolve("secret.mustache");
        Files.writeString(secret, "FILE-CONTENT", StandardCharsets.UTF_8);
        String partial = "{{> " + secret.toUri().toString().replaceFirst("\\.mustache$", "") + "}}";

        assertThat(compileWithTheLibrariesDefaultResolver(partial)).isEqualTo("FILE-CONTENT");
        assertThatThrownBy(() -> engine("mustache").eval(partial, new SimpleBindings()))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("not found");
    }

    @Test
    void mustachePartialCannotFetchAUrl() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] body = "REMOTE-CONTENT".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/x";

            assertThatThrownBy(() -> engine("mustache").eval("{{> " + url + "}}", new SimpleBindings()))
                    .isInstanceOf(ScriptException.class)
                    .hasStackTraceContaining("not found");
            assertThat(requests).as("requests the template made").hasValue(0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void thymeleafTextCannotCallStaticJavaTypes() {
        assertThatThrownBy(
                        () -> engine("thymeleaf").eval("[[${@java.lang.Runtime@getRuntime()}]]", new SimpleBindings()))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("access to static classes or parameters is forbidden");
    }

    @Test
    void thymeleafCannotLoadAClassOrReachItsOwnContext() {
        SimpleBindings name = new SimpleBindings(Map.of("name", "x"));

        assertThatThrownBy(() -> engine("thymeleaf").eval("[[${name.class.forName('java.lang.Runtime')}]]", name))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("Accessing member 'forName' is forbidden for type 'class java.lang.Class'");
        assertThatThrownBy(() -> engine("thymeleaf").eval("[[${#ctx}]]", name))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("Access to variable '#ctx' is forbidden in this context");
    }

    @Test
    void thymeleafHasNoTemplateResolverForFragmentsSoInsertFailsAndAReplacedPathIsOnlyText() throws ScriptException {
        assertThatThrownBy(() -> engine("thymeleaf-html")
                        .eval("<div th:insert=\"~{footer :: x}\">a</div>", new SimpleBindings()))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("template or fragment could not be resolved");
        // a path in th:replace is a string literal, not a template to load
        assertThat(engine("thymeleaf-html").eval("<div th:replace=\"/etc/hosts\">a</div>", new SimpleBindings()))
                .isEqualTo("/etc/hosts");
    }

    /** The values of variables are data: a value that looks like a template is printed as it is, never evaluated. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "mustache|{{{v}}}|true",
                "mustache|{{v}}|false",
                "velocity|$v|true",
                "thymeleaf|[(${v})]|true",
                "thymeleaf|[[${v}]]|false",
                "thymeleaf-html|<p th:utext=\"${v}\">x</p>|true",
                "thymeleaf-html|<p th:text=\"${v}\">x</p>|false"
            })
    void aVariableValueThatLooksLikeATemplateIsNotEvaluated(String language, String template, boolean raw)
            throws ScriptException {
        String value = "{{other}} $other #set($x=1) [[${other}]] th:text";
        Object rendered = engine(language).eval(template, new SimpleBindings(Map.of("v", value, "other", "LEAK")));

        assertThat(rendered.toString()).doesNotContain("LEAK");
        if (raw) {
            assertThat(rendered.toString()).contains(value);
        }
    }

    private static String withoutExtension(Path file) {
        return file.toString().replaceFirst("\\.mustache$", "");
    }

    private static String compileWithTheLibrariesDefaultResolver(String template) throws IOException {
        StringWriter out = new StringWriter();
        new DefaultMustacheFactory()
                .compile(new StringReader(template), "template.mustache")
                .execute(out, Map.of())
                .flush();
        return out.toString();
    }
}
