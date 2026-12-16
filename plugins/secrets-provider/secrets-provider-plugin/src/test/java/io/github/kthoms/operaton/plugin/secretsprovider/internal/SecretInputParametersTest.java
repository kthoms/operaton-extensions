/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretFunctions;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.ConstantValueProvider;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.ListValueProvider;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.MapValueProvider;
import org.operaton.bpm.engine.impl.core.variable.mapping.value.ParameterValueProvider;
import org.operaton.bpm.engine.impl.el.ElValueProvider;
import org.operaton.bpm.engine.impl.el.JuelExpressionManager;
import org.operaton.bpm.engine.variable.value.TypedValue;

class SecretInputParametersTest {

    private final JuelExpressionManager expressions = new JuelExpressionManager();

    @BeforeEach
    void registerFunctions() throws NoSuchMethodException {
        Method secret = SecretFunctions.class.getMethod("secret", String.class);
        expressions.addFunction("secret", secret);
        expressions.addFunction("mysecret", secret);
    }

    private ParameterValueProvider el(String expression) {
        return new ElValueProvider(expressions.createExpression(expression));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "${secret('a/b')}",
                "${secret ('a/b')}",
                "${'Bearer '.concat(secret('a/b'))}",
                "${x == null ? secret(name) : ''}",
                "#{secret('a/b')}",
                "${vault.secret('a/b')}"
            })
    void expressionsThatCallTheFunctionAreDetected(String expression) {
        assertThat(SecretInputParameters.callsSecret(el(expression))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"${mysecret('a/b')}", "${secretName}", "${secretary}"})
    void othersAreNot(String expression) {
        assertThat(SecretInputParameters.callsSecret(el(expression))).isFalse();
    }

    @Test
    void listsAndMapsAreSearched() {
        assertThat(SecretInputParameters.callsSecret(
                        new ListValueProvider(List.of(el("${a}"), el("${secret('a/b')}")))))
                .isTrue();
        TreeMap<ParameterValueProvider, ParameterValueProvider> map = new TreeMap<>();
        map.put(el("key"), el("${secret('a/b')}"));
        assertThat(SecretInputParameters.callsSecret(new MapValueProvider(map))).isTrue();
        assertThat(SecretInputParameters.callsSecret(new ConstantValueProvider("secret('a/b')")))
                .isFalse();
    }

    @Test
    void onlyExactCallsWithALiteralNameAreEnabledEachForItself() {
        assertThat(SecretInputParameters.marked(el("${secret('crm/api-token')}")))
                .isInstanceOf(SecretValueProvider.class);
        assertThat(SecretInputParameters.marked(el("#{ secret( \"a/b\" ) }"))).isInstanceOf(SecretValueProvider.class);
        assertThat(SecretInputParameters.marked(el("${'Bearer '.concat(secret('a/b'))}")))
                .isInstanceOf(ElValueProvider.class);
        assertThat(SecretInputParameters.marked(el("${secret(name)}"))).isInstanceOf(ElValueProvider.class);
        TreeMap<ParameterValueProvider, ParameterValueProvider> map = new TreeMap<>();
        map.put(el("key"), el("${secret('x/y')}"));
        map.put(el("other"), el("${probe.call()}"));
        MapValueProvider marked = (MapValueProvider) SecretInputParameters.marked(new MapValueProvider(map));
        assertThat(marked.getProviderMap().values())
                .hasSize(2)
                .hasAtLeastOneElementOfType(SecretValueProvider.class)
                .hasAtLeastOneElementOfType(ElValueProvider.class);
    }

    @Test
    void valuesBecomeTransientAndTextIsHiddenFromToString() {
        TypedValue text = SecretInputParameter.transientValue("s3cr3t-value");
        assertThat(text.isTransient()).isTrue();
        assertThat(text.getValue()).isEqualTo("s3cr3t-value");
        assertThat(text.toString()).doesNotContain("s3cr3t-value");

        TypedValue map = SecretInputParameter.transientValue(Map.of("k", "v"));
        assertThat(map.isTransient()).isTrue();
        assertThat(SecretInputParameter.transientValue(null).isTransient()).isTrue();
    }
}
