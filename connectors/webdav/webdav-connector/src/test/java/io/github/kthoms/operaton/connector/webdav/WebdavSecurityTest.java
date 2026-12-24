/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Secrets and hostile values: credential-named inputs are refused for connectors and delegates, and
 * no value a caller or a server supplies appears in a failure message or any of its causes.
 */
class WebdavSecurityTest {

    private static final String HOSTILE = "HOSTILE-VALUE-7c1d";

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    @BeforeAll
    static void container() {
        WebdavContainerSupport.ensureStarted();
    }

    @BeforeEach
    void deploy() {
        var deployment = engine.getRepositoryService().createDeployment().name("webdav-security");
        for (String name : new String[] {
            "webdav-secret-per-call", "webdav-url-per-call", "webdav-delegate-secret", "webdav-delegate-url"
        }) {
            deployment.addClasspathResource("bpmn/" + name + ".bpmn");
        }
        engine.manageDeployment(deployment.deploy());
    }

    private static String chain(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t.getMessage()).append('\n');
        }
        return text.toString();
    }

    @Test
    void aPasswordOnAConnectorCallIsRefusedAndNeverShown() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("webdav-secret-per-call"))
                .satisfies(e -> assertThat(chain(e))
                        .contains("parameter 'password' is not accepted on a call")
                        .doesNotContain("hunter2-per-call"));
    }

    @Test
    void anEndpointOnAConnectorCallIsRefused() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("webdav-url-per-call"))
                .satisfies(e -> assertThat(chain(e))
                        .contains("parameter 'baseUrl' is not accepted on a call")
                        .doesNotContain("169.254"));
    }

    @Test
    void aTokenOrUrlInADelegateInputIsRefusedBeforeAnyRequestIsMade() {
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("webdav-delegate-secret"))
                .satisfies(e -> assertThat(chain(e))
                        .contains("parameter 'token' is not accepted on a call")
                        .doesNotContain("tok-123"));
        assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("webdav-delegate-url"))
                .satisfies(e -> assertThat(chain(e))
                        .contains("parameter 'url' is not accepted on a call")
                        .doesNotContain("evil.example"));
        assertThat(WebdavContainerSupport.exists("/x.txt")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "password",
                "Password",
                "token",
                "bearerToken",
                "secret",
                "url",
                "baseUrl",
                "uri",
                "endpoint",
                "host",
                "port",
                "username",
                "authorization",
                "allowInsecureHttp"
            })
    void everyCredentialOrEndpointNamedLocalVariableIsRefusedForEveryAction(String name) {
        for (WebdavAction action : WebdavAction.values()) {
            Map<String, Object> locals = new HashMap<>();
            locals.put("path", "/x");
            locals.put(name, "value-" + HOSTILE);

            assertThatThrownBy(() -> action.delegateParameters(locals))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("is not accepted on a call")
                    .satisfies(e -> assertThat(chain(e)).doesNotContain(HOSTILE));
            assertThatThrownBy(() -> action.execute(Map.of("path", "/x", name, "value-" + HOSTILE)))
                    .satisfies(e -> assertThat(chain(e)).doesNotContain(HOSTILE));
        }
    }

    @ParameterizedTest
    @EnumSource(WebdavAction.class)
    void aDelegateReadsOnlyTheDeclaredParametersOfItsAction(WebdavAction action) {
        Map<String, Object> locals = new HashMap<>();
        locals.put("somethingTheModellerOwns", "keep");
        locals.put("resultPrefix", "x");
        for (String parameter : action.parameterNames()) {
            locals.put(parameter, "p");
        }

        assertThat(action.delegateParameters(locals).keySet())
                .containsExactlyInAnyOrderElementsOf(action.parameterNames());
    }

    @Test
    void anUnknownParameterNameIsShownOnlyWhenItLooksLikeAName() {
        Map<String, Object> parameters = Map.of("path", "/x", "ok-name_1.2", "v", HOSTILE + " /../ ${x}", "v");

        assertThatThrownBy(() -> WebdavAction.LIST.execute(parameters))
                .isInstanceOf(WebdavConnectorException.class)
                .satisfies(e -> assertThat(chain(e)).doesNotContain(HOSTILE));
    }

    @Test
    void valuesFromTheCallerNeverReachAFailureMessageOrItsCauses() {
        try (WebdavServer server = new WebdavServer("main", WebdavContainerSupport.demo());
                WebdavServerRegistry registry =
                        new WebdavServerRegistry(Map.of("main", WebdavContainerSupport.demo()), "main")) {
            List<Runnable> calls = List.of(
                    () -> registry.server(HOSTILE),
                    () -> server.open().get("/" + HOSTILE + "/missing.txt", 10, false),
                    () -> server.open()
                            .list(
                                    "/" + HOSTILE,
                                    new WebdavSession.ListOptions(
                                            e -> true, 1, java.util.EnumSet.allOf(WebdavResults.EntryType.class), 10)),
                    () -> server.open().delete("/" + HOSTILE, false, false),
                    () -> server.open().move("/" + HOSTILE, "/" + HOSTILE + "-2", false, false),
                    () -> server.open().copy("/" + HOSTILE, "/" + HOSTILE + "-2", false, false),
                    () -> server.open().put("/" + HOSTILE + "/a/b.txt", new byte[] {1}, false, false),
                    () -> server.open().mkcol("/" + HOSTILE + "/a/b", false),
                    () -> WebdavAction.GET.execute(registry, Map.of("path", "/" + HOSTILE, "maxSize", "x" + HOSTILE)),
                    () -> WebdavAction.LIST.execute(registry, Map.of("path", "/", "glob", HOSTILE + "{")),
                    () -> WebdavAction.LIST.execute(registry, Map.of("path", "/", "regex", "(" + HOSTILE)),
                    () -> WebdavAction.LIST.execute(registry, Map.of("path", "/", "types", List.of(HOSTILE))),
                    () -> WebdavAction.LIST.execute(registry, Map.of("path", "/", "depth", HOSTILE)),
                    () -> WebdavAction.PUT.execute(
                            registry, Map.of("path", "/a.txt", "content", new java.io.File(HOSTILE))),
                    () -> WebdavAction.PUT.execute(registry, Map.of("path", "/a.txt", "content", 42)),
                    () -> WebdavAction.MKCOL.execute(registry, Map.of("path", "/a", "parents", HOSTILE)),
                    () -> WebdavAction.byId(HOSTILE));
            for (Runnable call : calls) {
                assertThatThrownBy(call::run)
                        .satisfies(e -> assertThat(chain(e))
                                .as("the failure of one of %d calls", calls.size())
                                .doesNotContain(HOSTILE)
                                .doesNotContain("demo:demo")
                                .doesNotContain("throwaway-token"));
            }
        }
    }

    @Test
    void theServerWithItsSecretsHasNoSecretInAnyDescription() {
        WebdavServerConfig config = WebdavContainerSupport.demo();
        try (WebdavServer server = new WebdavServer("main", config)) {
            String shown = server + " " + config + " " + server.config();

            assertThat(shown)
                    .doesNotContain(WebdavContainerSupport.PASSWORD + "\"")
                    .doesNotContain("Basic ");
        }
    }
}
