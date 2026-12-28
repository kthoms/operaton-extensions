/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.IntegerValue;
import org.operaton.connect.Connectors;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorResponse;

class ForeignConnectorsTest {

    @BeforeAll
    static void register() {
        ForeignConnectors.registerAll();
    }

    private static ConnectorResponse run(String id, String parameter, Object value) {
        Connector<?> connector = Connectors.getConnector(id);
        assertThat(connector).as("connector '%s' in Operaton's registry", id).isNotNull();
        ConnectorRequest<?> request = connector.createRequest();
        request.setRequestParameter(parameter, value);
        return request.execute();
    }

    @Test
    void aForeignConnectorFromAnyExtensionIsRegisteredAndWorks() {
        ConnectorResponse response = run("fixture-echo", "value", "hello");

        assertThat((String) response.getResponseParameter("receivedType")).isEqualTo("java.lang.String");
    }

    @Test
    void anOperatonTypedValueCrossesAsParameterAndAForeignOneAsResponseValue() {
        ConnectorResponse response = run("fixture-echo", "value", Variables.stringValue("typed"));

        assertThat((String) response.getResponseParameter("receivedType"))
                .startsWith("org.finos.fluxnova.bpm.engine.variable.impl.value.");
        Object answer = response.getResponseParameter("answer");
        assertThat(answer).isInstanceOf(IntegerValue.class);
        assertThat(((IntegerValue) answer).getValue()).isEqualTo(5);
    }

    @Test
    void anIdOperatonProvidesItselfKeepsOperatonsConnector() {
        ConnectorResponse response = run("fixture-collide", "x", "y");

        assertThat((String) response.getResponseParameter("owner")).isEqualTo("operaton");
    }

    @Test
    void registeringAgainChangesNothing() {
        Connector<?> before = Connectors.getConnector("fixture-echo");

        ForeignConnectors.registerAll();

        assertThat((Object) Connectors.getConnector("fixture-echo")).isSameAs(before);
    }

    @Test
    void aForeignFailureReachesTheCallerAsItIs() {
        assertThatThrownBy(() -> run("fixture-fail", "value", "v"))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("fixture failure v");
    }

    @Test
    void aCheckedForeignFailureReachesTheCallerAsAConnectorExceptionWithTheCause() {
        assertThatThrownBy(() -> run("fixture-checked", "value", "v"))
                .isExactlyInstanceOf(org.operaton.connect.ConnectorException.class)
                .hasMessageContaining("fixture-checked")
                .hasMessageContaining("fixture io v")
                .hasCauseInstanceOf(java.io.IOException.class);
    }

    @Test
    void aNullParameterCrossesAsNull() {
        ConnectorResponse response = run("fixture-echo", "value", null);

        assertThat((String) response.getResponseParameter("receivedType")).isEqualTo("null");
    }

    private static final class Recording implements org.operaton.connect.spi.ConnectorRequestInterceptor {
        private final String name;
        private final java.util.List<String> log;
        private final Exception failure;

        Recording(String name, java.util.List<String> log, Exception failure) {
            this.name = name;
            this.log = log;
            this.failure = failure;
        }

        @Override
        public Object handleInvocation(org.operaton.connect.spi.ConnectorInvocation invocation) throws Exception {
            log.add(name + ":before:" + invocation.getRequest().getRequestParameter("value"));
            if (failure != null) {
                throw failure;
            }
            Object result = invocation.proceed();
            log.add(name + ":after");
            return result;
        }
    }

    private static <T> T withInterceptors(
            java.util.List<org.operaton.connect.spi.ConnectorRequestInterceptor> interceptors,
            java.util.function.Supplier<T> action) {
        Connector<?> connector = Connectors.getConnector("fixture-echo");
        interceptors.forEach(connector::addRequestInterceptor);
        try {
            return action.get();
        } finally {
            connector.getRequestInterceptors().removeAll(interceptors);
        }
    }

    @Test
    void interceptorsRunInOrderAroundTheForeignCallAndSeeTheParameters() {
        java.util.List<String> log = new java.util.ArrayList<>();
        ConnectorResponse response = withInterceptors(
                java.util.List.of(new Recording("a", log, null), new Recording("b", log, null)),
                () -> run("fixture-echo", "value", "hello"));

        assertThat(log).containsExactly("a:before:hello", "b:before:hello", "b:after", "a:after");
        assertThat((String) response.getResponseParameter("receivedType")).isEqualTo("java.lang.String");
    }

    @Test
    void aFailingInterceptorStopsTheChainBeforeTheForeignCallAndKeepsTheCause() {
        java.util.List<String> log = new java.util.ArrayList<>();
        java.io.IOException failure = new java.io.IOException("interceptor io");

        assertThatThrownBy(() -> withInterceptors(
                        java.util.List.of(new Recording("a", log, failure), new Recording("b", log, null)),
                        () -> run("fixture-echo", "value", "x")))
                .isExactlyInstanceOf(org.operaton.connect.ConnectorException.class)
                .hasMessageContaining("fixture-echo")
                .hasCause(failure);
        assertThat(log).containsExactly("a:before:x");
    }

    @Test
    void aRuntimeInterceptorFailureReachesTheCallerAsItIs() {
        java.util.List<String> log = new java.util.ArrayList<>();
        IllegalStateException failure = new IllegalStateException("interceptor boom");

        assertThatThrownBy(() -> withInterceptors(
                        java.util.List.of(new Recording("a", log, failure)), () -> run("fixture-echo", "value", "x")))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("interceptor boom");
    }
}
