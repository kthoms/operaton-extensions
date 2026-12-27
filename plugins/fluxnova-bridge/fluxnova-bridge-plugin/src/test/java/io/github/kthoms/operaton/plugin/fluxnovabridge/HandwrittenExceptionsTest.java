/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import org.finos.fluxnova.bpm.engine.AuthorizationException;
import org.finos.fluxnova.bpm.engine.ClassLoadingException;
import org.finos.fluxnova.bpm.engine.MismatchingMessageCorrelationException;
import org.finos.fluxnova.bpm.engine.ProcessEngineException;
import org.finos.fluxnova.bpm.engine.TaskAlreadyClaimedException;
import org.finos.fluxnova.bpm.engine.WrongDbException;
import org.finos.fluxnova.bpm.engine.authorization.MissingAuthorization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The hand-written engine exceptions with an Operaton counterpart translate to it and back keeping class, message,
 * cause, code and state (unit level: exceptions are plain objects).
 */
class HandwrittenExceptionsTest {

    private static final RuntimeException CAUSE = new IllegalStateException("root");

    /** The Operaton exception and how to read its state on either side. */
    static Stream<Arguments> exceptions() {
        org.operaton.bpm.engine.authorization.MissingAuthorization missing =
                new org.operaton.bpm.engine.authorization.MissingAuthorization("READ", "Task", "t1");
        return Stream.of(
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.TaskAlreadyClaimedException("t1", "ada")),
                        TaskAlreadyClaimedException.class,
                        (Function<Object, String>) e -> e instanceof TaskAlreadyClaimedException f
                                ? f.getTaskId() + "/" + f.getTaskAssignee()
                                : ((org.operaton.bpm.engine.TaskAlreadyClaimedException) e).getTaskId() + "/"
                                        + ((org.operaton.bpm.engine.TaskAlreadyClaimedException) e).getTaskAssignee()),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.MismatchingMessageCorrelationException(
                                "order", "bk-1", Map.of("k", 1))),
                        MismatchingMessageCorrelationException.class,
                        (Function<Object, String>) e -> "-"),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.AuthorizationException(
                                "ada", new ArrayList<>(List.of(missing)))),
                        AuthorizationException.class,
                        (Function<Object, String>) HandwrittenExceptionsTest::authorizationState),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.AuthorizationException("ada", "READ", "Task", "t1")),
                        AuthorizationException.class,
                        (Function<Object, String>) HandwrittenExceptionsTest::authorizationState),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.AuthorizationException("plain message")),
                        AuthorizationException.class,
                        (Function<Object, String>) e -> "-"),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.AuthenticationException("ada")),
                        org.finos.fluxnova.bpm.engine.AuthenticationException.class,
                        (Function<Object, String>) e -> "-"),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.AuthenticationException(
                                "o'brien", new java.util.Date(1_774_745_999_000L))),
                        org.finos.fluxnova.bpm.engine.AuthenticationException.class,
                        (Function<Object, String>) e -> "-"),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.AuthenticationException("ada", "wrong password.\nagain")),
                        org.finos.fluxnova.bpm.engine.AuthenticationException.class,
                        (Function<Object, String>) e -> "-"),
                Arguments.of(
                        new org.operaton.bpm.engine.ClassLoadingException("cannot load", "com.example.X", CAUSE),
                        ClassLoadingException.class,
                        (Function<Object, String>) e -> e instanceof ClassLoadingException f
                                ? f.getClassName()
                                : ((org.operaton.bpm.engine.ClassLoadingException) e).getClassName()),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.WrongDbException("2.0.0", "1.9.0")),
                        WrongDbException.class,
                        (Function<Object, String>) e -> e instanceof WrongDbException f
                                ? f.getLibraryVersion() + "/" + f.getDbVersion()
                                : ((org.operaton.bpm.engine.WrongDbException) e).getLibraryVersion() + "/"
                                        + ((org.operaton.bpm.engine.WrongDbException) e).getDbVersion()),
                Arguments.of(
                        withCause(new org.operaton.bpm.engine.ParseException(
                                "cannot parse", "a.bpmn", new ArrayList<>(), new ArrayList<>())),
                        org.finos.fluxnova.bpm.engine.ParseException.class,
                        (Function<Object, String>) e -> e instanceof org.finos.fluxnova.bpm.engine.ParseException f
                                ? f.getResorceReports().get(0).getResourceName()
                                : ((org.operaton.bpm.engine.ParseException) e)
                                        .getResourceReports()
                                        .get(0)
                                        .getResourceName()));
    }

    private static String authorizationState(Object e) {
        if (e instanceof AuthorizationException f) {
            return f.getUserId() + "/" + f.getViolatedPermissionName() + "/" + f.getResourceType() + "/"
                    + f.getResourceId() + "/" + f.getMissingAuthorizations().size();
        }
        org.operaton.bpm.engine.AuthorizationException o = (org.operaton.bpm.engine.AuthorizationException) e;
        return o.getUserId() + "/" + o.getViolatedPermissionName() + "/" + o.getResourceType() + "/" + o.getResourceId()
                + "/" + o.getMissingAuthorizations().size();
    }

    private static <T extends RuntimeException> T withCause(T e) {
        e.initCause(CAUSE);
        return e;
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("exceptions")
    void translatesBothWaysKeepingMessageCauseCodeAndState(
            org.operaton.bpm.engine.ProcessEngineException operaton,
            Class<? extends ProcessEngineException> foreignClass,
            Function<Object, String> state) {
        operaton.setCode(40_001);
        RuntimeException foreign = Exceptions.toForeign(operaton);
        assertThat(foreign).isExactlyInstanceOf(foreignClass).hasMessage(operaton.getMessage());
        assertThat(foreign.getCause()).isSameAs(operaton); // the translated exception's cause is the original
        assertThat(((ProcessEngineException) foreign).getCode()).isEqualTo(40_001);
        assertThat(state.apply(foreign)).isEqualTo(state.apply(operaton));

        Exception back = Exceptions.toOperaton(foreign);
        assertThat(back).isExactlyInstanceOf(operaton.getClass()).hasMessage(operaton.getMessage());
        assertThat(back.getCause()).isSameAs(foreign);
        assertThat(((org.operaton.bpm.engine.ProcessEngineException) back).getCode())
                .isEqualTo(40_001);
        assertThat(state.apply(back)).isEqualTo(state.apply(operaton));
    }

    /** A Fluxnova 7 AuthenticationException, from each constructor, reaches Operaton with class and message verbatim. */
    @Test
    void foreignAuthenticationExceptionsTranslateVerbatim() {
        for (org.finos.fluxnova.bpm.engine.AuthenticationException foreign : List.of(
                new org.finos.fluxnova.bpm.engine.AuthenticationException("ada"),
                new org.finos.fluxnova.bpm.engine.AuthenticationException("ada", new java.util.Date(0)),
                new org.finos.fluxnova.bpm.engine.AuthenticationException("ada", "custom text"))) {
            Exception operaton = Exceptions.toOperaton(foreign);
            assertThat(operaton)
                    .isExactlyInstanceOf(org.operaton.bpm.engine.AuthenticationException.class)
                    .hasMessage(foreign.getMessage());
            assertThat(operaton.getCause()).isSameAs(foreign);
            RuntimeException back = Exceptions.toForeign((RuntimeException) operaton);
            assertThat(back)
                    .isExactlyInstanceOf(org.finos.fluxnova.bpm.engine.AuthenticationException.class)
                    .hasMessage(foreign.getMessage());
        }
    }

    /** The foreign constructors build the same messages as Operaton's for the same arguments. */
    @Test
    void foreignConstructorsBuildOperatonsMessages() {
        assertThat(new TaskAlreadyClaimedException("t1", "ada").getMessage())
                .isEqualTo(new org.operaton.bpm.engine.TaskAlreadyClaimedException("t1", "ada").getMessage());
        assertThat(new AuthorizationException("ada", "READ", "Task", "t1").getMessage())
                .isEqualTo(
                        new org.operaton.bpm.engine.AuthorizationException("ada", "READ", "Task", "t1").getMessage());
        assertThat(AuthorizationException.generateMissingAuthorizationsList(
                        List.of(new MissingAuthorization("READ", "Task", "t1"))))
                .isEqualTo(org.operaton.bpm.engine.AuthorizationException.generateMissingAuthorizationsList(
                        List.of(new org.operaton.bpm.engine.authorization.MissingAuthorization("READ", "Task", "t1"))));
        assertThat(new MissingAuthorization("READ", "Task", "t1").toString()).contains("READ", "Task", "t1");
        assertThat(new org.finos.fluxnova.bpm.engine.AuthenticationException("ada").getMessage())
                .isEqualTo(new org.operaton.bpm.engine.AuthenticationException("ada").getMessage());
    }
}
