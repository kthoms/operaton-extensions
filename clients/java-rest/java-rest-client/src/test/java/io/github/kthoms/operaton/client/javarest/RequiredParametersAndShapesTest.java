/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.client.javarest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.client.javarest.api.DeploymentApi;
import io.github.kthoms.operaton.client.javarest.api.VersionApi;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A required parameter that is left out is an error before anything is sent; a model answer that is not an object is unreadable. */
class RequiredParametersAndShapesTest {

    private StubServer stub;

    @BeforeEach
    void start() {
        stub = new StubServer();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private static List<Class<?>> apiClasses() throws Exception {
        Path classes = Path.of(DeploymentApi.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        List<Class<?>> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(classes.resolve("io/github/kthoms/operaton/client/javarest/api"))) {
            for (Path file : files.filter(f -> f.getFileName().toString().endsWith("Api.class"))
                    .toList()) {
                found.add(Class.forName("io.github.kthoms.operaton.client.javarest.api."
                        + file.getFileName().toString().replace(".class", "")));
            }
        }
        return found;
    }

    /** A value that is not null for a parameter type, so that the one parameter under test is the only one left out. */
    private static Object valueFor(Class<?> type) throws ReflectiveOperationException {
        if (type == String.class) {
            return "x";
        }
        if (type == Boolean.class) {
            return Boolean.TRUE;
        }
        if (type == Integer.class) {
            return 1;
        }
        if (type == Long.class) {
            return 1L;
        }
        if (type == Double.class) {
            return 1.0;
        }
        if (type == java.time.OffsetDateTime.class) {
            return java.time.OffsetDateTime.now();
        }
        if (type == BinaryContent.class) {
            return BinaryContent.of("a.bin", new byte[0]);
        }
        if (type == List.class) {
            return new ArrayList<>();
        }
        if (type == Map.class) {
            return Map.of();
        }
        if (type == Object.class) {
            return "x";
        }
        return type.getDeclaredConstructor().newInstance();
    }

    @Test
    void everyRequiredParameterOfEveryOperationIsCheckedBeforeAnythingIsSent() throws Exception {
        ApiClient client = stub.apiClient();
        int checked = 0;
        List<String> primitives = new ArrayList<>();
        List<String> unchecked = new ArrayList<>();
        for (Class<?> apiClass : apiClasses()) {
            Object api = apiClass.getConstructor(ApiClient.class).newInstance(client);
            for (Method method : apiClass.getDeclaredMethods()) {
                Parameter[] parameters = method.getParameters();
                Parameter last = parameters.length == 0 ? null : parameters[parameters.length - 1];
                boolean headersVariant = last != null
                        && last.getType() == Map.class
                        && last.getParameterizedType()
                                .getTypeName()
                                .equals("java.util.Map<java.lang.String, java.lang.String>");
                boolean plain = Modifier.isPublic(method.getModifiers())
                        && !method.getName().endsWith("WithHttpInfo")
                        && parameters.length > 0
                        && !parameters[0].getType().getSimpleName().startsWith("API")
                        && !headersVariant;
                if (!plain) {
                    continue;
                }
                for (int i = 0; i < parameters.length; i++) {
                    if (parameters[i].getType().isPrimitive()) {
                        primitives.add(apiClass.getSimpleName() + "." + method.getName());
                        continue;
                    }
                    if (parameters[i].getAnnotatedType().isAnnotationPresent(Nullable.class)) {
                        continue; // optional
                    }
                    Object[] args = new Object[parameters.length];
                    for (int j = 0; j < args.length; j++) {
                        args[j] = j == i ? null : valueFor(parameters[j].getType());
                    }
                    int before = stub.requests.size();
                    try {
                        method.invoke(api, args);
                        unchecked.add(apiClass.getSimpleName() + "." + method.getName() + " parameter "
                                + parameters[i].getName());
                    } catch (InvocationTargetException e) {
                        if (!(e.getCause() instanceof ApiException api400) || api400.getCode() != 400) {
                            unchecked.add(apiClass.getSimpleName() + "." + method.getName() + " parameter "
                                    + parameters[i].getName() + " -> " + e.getCause());
                        }
                    }
                    assertThat(stub.requests)
                            .as(method.getName() + " " + parameters[i].getName())
                            .hasSize(before);
                    checked++;
                }
            }
        }
        assertThat(primitives)
                .as("a required value type that a default (0, false) would stand in for")
                .isEmpty();
        assertThat(unchecked)
                .as("required parameters left out without an error before sending")
                .isEmpty();
        assertThat(checked).as("required parameters tried").isGreaterThan(200);
    }

    // ------------------------------------------------------------------------------------------------- shape of an
    // answer

    @Test
    void anythingButAnObjectWhereAModelIsDueIsUnreadable() {
        for (String body : List.of("[]", "[\"x\"]", "\"x\"", "5", "true", "[{}]")) {
            stub.answering(StubServer.Response.json(200, body));
            assertThatThrownBy(() -> new VersionApi(stub.apiClient()).getRestAPIVersion())
                    .as(body)
                    .isInstanceOfSatisfying(ApiException.class, e -> {
                        assertThat(e.getCode()).isEqualTo(200);
                        assertThat(e.getResponseBody()).isEqualTo(body);
                    });
        }
    }

    // ------------------------------------------------------------------------------------------------- upload names

    @Test
    void anUploadNameThatTheEngineWouldChangeIsRefusedWithAClearMessage() {
        for (String name : List.of(
                " a.bpmn",
                "a.bpmn ",
                "  ",
                "=?UTF-8?Q?a=20b?=",
                "=?UTF-8?B?YWJj?=",
                "=?utf-8?q?x?=",
                "=?UTF-8?Q?a?b=20c?=.bpmn",
                "x =?UTF-8?Q?a?=",
                "=?UTF-32?Q?a?=",
                "=?IBM037?B?YWJj?=",
                "=?no-such-charset?Q?a?=",
                "\ud800")) {
            assertThatThrownBy(() -> BinaryContent.of(name, new byte[0]))
                    .as("'" + name + "'")
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("fileName");
        }
        // names that arrive unchanged stay accepted: inner spaces, backslash (also trailing), slash, semicolon, %22,
        // apostrophes
        for (String name : List.of(
                "a b.bpmn",
                "a\\b",
                "trailing\\",
                "a/b",
                "a;b",
                "a%22b",
                "a''b",
                "ü.bpmn",
                "a=?UTF-8?Q?b?=.bpmn",
                "(=?UTF-8?Q?a=20b?=).bpmn",
                "=?UTF-8?Q?a b?=",
                "\ud83d\ude00.bin")) {
            assertThat(BinaryContent.of(name, new byte[0]).getFileName()).isEqualTo(name);
        }
    }
}
