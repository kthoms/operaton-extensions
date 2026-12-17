/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.templateengines;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import javax.script.Bindings;
import javax.script.ScriptContext;
import javax.script.ScriptEngine;
import javax.script.ScriptException;
import javax.script.SimpleBindings;
import javax.script.SimpleScriptContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The behaviour of the engines themselves, driven through the JSR 223 API without a process engine. */
class ScriptEngineBehaviourTest {

    private static ScriptEngine engine(String language) {
        ScriptEngine engine = new javax.script.ScriptEngineManager().getEngineByName(language);
        assertThat(engine).as("script engine " + language).isNotNull();
        return engine;
    }

    private static Object render(String language, String template, Bindings bindings) throws ScriptException {
        return engine(language).eval(template, bindings);
    }

    private static Bindings bindings(Object... keyValues) {
        Bindings bindings = new SimpleBindings();
        for (int i = 0; i < keyValues.length; i += 2) {
            bindings.put((String) keyValues[i], keyValues[i + 1]);
        }
        return bindings;
    }

    @Test
    void mustacheEscapesHtmlInDoubleBracesAndNotInTripleBraces() throws ScriptException {
        Bindings bindings = bindings("name", "Tom & Jerry <3");

        assertThat(render("mustache", "{{name}}", bindings)).isEqualTo("Tom &amp; Jerry &lt;3");
        assertThat(render("mustache", "{{{name}}}", bindings)).isEqualTo("Tom & Jerry <3");
        assertThat(render("mustache", "{{&name}}", bindings)).isEqualTo("Tom & Jerry <3");
    }

    @Test
    void mustacheEscapesTheApostropheAndTheQuoteInDoubleBraces() throws ScriptException {
        Bindings bindings = bindings("name", "O'Brien \"Sons\"");

        assertThat(render("mustache", "{{name}}", bindings)).isEqualTo("O&#39;Brien &quot;Sons&quot;");
        assertThat(render("mustache", "{{{name}}}", bindings)).isEqualTo("O'Brien \"Sons\"");
    }

    @Test
    void mustacheRendersAnUnboundNameAsNothingAndSelectsTheInvertedSection() throws ScriptException {
        assertThat(render("mustache", "[{{missing}}]{{^missing}} none{{/missing}}", bindings()))
                .isEqualTo("[] none");
    }

    @Test
    void mustacheReadsNestedPropertiesOfMapsAndBeans() throws ScriptException {
        Bindings bindings = bindings("order", java.util.Map.of("customer", java.util.Map.of("name", "Alice")));

        assertThat(render("mustache", "{{order.customer.name}}", bindings)).isEqualTo("Alice");
    }

    @Test
    void mustacheReadsPartialsFromTheClassPath() throws ScriptException {
        assertThat(render("mustache", "Hi {{customer}}. {{> partials/footer}}", bindings("customer", "Alice")))
                .isEqualTo("Hi Alice. Regards, the shop");
    }

    @Test
    void velocityReadsPartialsFromTheClassPathOnly() throws ScriptException {
        assertThat(render("velocity", "Hi $customer. #parse(\"templates/footer.vm\")", bindings("customer", "Alice")))
                .isEqualTo("Hi Alice. Regards, the shop");
        assertThatThrownBy(() -> render("velocity", "#include(\"/etc/hosts\")", bindings()))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("Unable to find resource '/etc/hosts'");
    }

    @Test
    void velocityTemplatesCannotReachTheClassLoader() {
        assertThatThrownBy(() -> render("velocity", "$name.getClass().getClassLoader()", bindings("name", "Alice")))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("does not contain method getClassLoader()");
    }

    @Test
    void velocityTemplatesCannotLoadAClassByName() {
        assertThatThrownBy(() ->
                        render("velocity", "$name.getClass().forName('java.lang.Runtime')", bindings("name", "Alice")))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("does not contain method forName(java.lang.String)");
    }

    @Test
    void velocityTemplatesCannotCallMethodsOfAThread() {
        Bindings bindings = bindings("thread", Thread.currentThread());

        assertThatThrownBy(() -> render("velocity", "$thread.getName()", bindings))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("'java.lang.Thread' does not contain method getName()");
        assertThatThrownBy(() -> render("velocity", "$thread.name", bindings))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("'java.lang.Thread' does not contain property 'name'");
    }

    @Test
    void velocityArithmeticOnSomethingThatIsNotANumberFails() {
        assertThatThrownBy(() -> render("velocity", "#set($x = $name * 2)$x", bindings("name", "Alice")))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("Left side of math operation ($name) is not a Number");
    }

    @Test
    void velocitySetStaysLocalToTheEvaluationAndDoesNotWriteIntoTheBindings() throws ScriptException {
        Bindings bindings = bindings("name", "Alice");

        assertThat(render("velocity", "#set($greeting = \"Hi $name\")$greeting", bindings))
                .isEqualTo("Hi Alice");
        assertThat(bindings.keySet()).containsExactly("name");
    }

    @Test
    void velocityEscapesNothingAndHonoursTheStrictIfOnAnUnboundReference() throws ScriptException {
        assertThat(render("velocity", "#if($missing)yes#{else}no#end $name", bindings("name", "<b>")))
                .isEqualTo("no <b>");
    }

    @Test
    void thymeleafEscapesDoubleBracketsAndHtmlAttributesAndNotTheUnescapedForm() throws ScriptException {
        Bindings bindings = bindings("name", "Tom & Jerry <3");

        assertThat(render("thymeleaf", "[[${name}]]", bindings)).isEqualTo("Tom &amp; Jerry &lt;3");
        assertThat(render("thymeleaf", "[(${name})]", bindings)).isEqualTo("Tom & Jerry <3");
        assertThat(render("thymeleaf-html", "<p th:text=\"${name}\">x</p>", bindings))
                .isEqualTo("<p>Tom &amp; Jerry &lt;3</p>");
    }

    @Test
    void thymeleafFormatsNumbersWithRootLocaleUnlessALocaleIsBound() throws ScriptException {
        String template = "[[${#numbers.formatDecimal(price, 1, 2)}]]";

        assertThat(render("thymeleaf", template, bindings("price", 1234.5))).isEqualTo("1234.50");
        assertThat(render("thymeleaf", template, bindings("price", 1234.5, "locale", Locale.GERMANY)))
                .isEqualTo("1234,50");
    }

    @Test
    void thymeleafReadsTheVariablesWhenAskedAndSeesAnUnboundVariableAsNull() throws ScriptException {
        assertThat(render("thymeleaf", "[# th:if=\"${missing == null}\"]unbound[/]", bindings()))
                .isEqualTo("unbound");
    }

    @Test
    void aPropertyOfAnUnboundThymeleafVariableIsAnError() {
        assertThatThrownBy(() -> render("thymeleaf", "[[${missing.name}]]", bindings()))
                .isInstanceOf(ScriptException.class)
                .hasStackTraceContaining("Exception evaluating OGNL expression: \"missing.name\"");
    }

    @Test
    void thymeleafKeepsItsOwnVariablesApartFromTheBindingsAndSeesTheBindingsInsideThem() throws ScriptException {
        Bindings bindings = bindings("items", List.of("a", "b"), "prefix", "-");

        assertThat(render("thymeleaf", "[# th:each=\"item : ${items}\"][[${prefix}]][[${item}]][/]", bindings))
                .isEqualTo("-a-b");
        assertThat(render("thymeleaf", "[# th:with=\"prefix='+'\"][[${prefix}]][/][[${prefix}]]", bindings))
                .isEqualTo("+-");
        assertThat(bindings.keySet()).containsExactlyInAnyOrder("items", "prefix");
    }

    @Test
    void theFileNameOfTheScriptContextNamesTheTemplateInTheMessage() {
        ScriptEngine engine = engine("mustache");
        ScriptContext context = new SimpleScriptContext();
        context.setBindings(new SimpleBindings(), ScriptContext.ENGINE_SCOPE);
        context.setAttribute(ScriptEngine.FILENAME, "mail/confirmation.mustache", ScriptContext.ENGINE_SCOPE);

        assertThatThrownBy(() -> engine.eval("{{#open}}", context))
                .isInstanceOf(ScriptException.class)
                .hasMessageContaining("mustache template 'mail/confirmation.mustache' failed")
                .hasCauseInstanceOf(com.github.mustachejava.MustacheException.class);
    }

    @Test
    void withoutAFileNameTheMessageNamesTheLanguageOnlyAndNeverTheTemplateText() {
        assertThatThrownBy(() -> render("mustache", "secret text {{#open}}", bindings()))
                .isInstanceOf(ScriptException.class)
                .hasMessageStartingWith("mustache template failed: ")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret text"));
    }

    @ParameterizedTest
    @EnumSource(
            value = TemplateCase.class,
            names = {"MUSTACHE", "VELOCITY", "THYMELEAF"})
    void oneEngineInstanceRendersCorrectlyOnManyThreads(TemplateCase template) throws Exception {
        renderOnManyThreads(
                engine(template.language),
                template.templateText(),
                (customer, i) ->
                        "Dear " + customer + ",\norder " + i + " contains:\n- A" + i + "\n- B" + i + "\nThank you!");
    }

    @Test
    void oneThymeleafHtmlEngineInstanceRendersCorrectlyOnManyThreads() throws Exception {
        renderOnManyThreads(
                engine("thymeleaf-html"),
                "<p th:text=\"${customer}\">x</p><i th:each=\"item : ${items}\" th:text=\"${item}\">y</i>",
                (customer, i) -> "<p>" + customer + "</p><i>A" + i + "</i><i>B" + i + "</i>");
    }

    private static void renderOnManyThreads(
            ScriptEngine shared, String text, BiFunction<String, Integer, String> expected) throws Exception {
        int threads = 8;
        int rendersPerThread = 150;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int thread = t;
                Callable<Integer> work = () -> {
                    int correct = 0;
                    for (int i = 0; i < rendersPerThread; i++) {
                        String customer = "customer-" + thread + "-" + i;
                        Bindings bindings =
                                bindings("customer", customer, "orderId", (long) i, "items", List.of("A" + i, "B" + i));
                        if (expected.apply(customer, i).equals(shared.eval(text, bindings))) {
                            correct++;
                        }
                    }
                    return correct;
                };
                results.add(pool.submit(work));
            }
            for (Future<Integer> result : results) {
                assertThat(result.get(60, TimeUnit.SECONDS)).isEqualTo(rendersPerThread);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
