/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.AuthorizationException;
import org.operaton.bpm.engine.BadUserRequestException;
import org.operaton.bpm.engine.MismatchingMessageCorrelationException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.exception.NotFoundException;
import org.operaton.bpm.engine.exception.NotValidException;
import org.operaton.bpm.engine.exception.NullValueException;

/** Class-level table of the error mapping: only the named user errors reach the client with their message. */
class GraphQlApiErrorsTest {

    @Test
    void namedUserErrorsAreClassified() {
        Map<Throwable, GraphQlApiErrorType> expected = Map.of(
                new AuthenticationRequiredException("x"), GraphQlApiErrorType.UNAUTHORIZED,
                new AuthorizationException("x"), GraphQlApiErrorType.FORBIDDEN,
                new GraphQlApiArgumentException("x"), GraphQlApiErrorType.BAD_REQUEST,
                new BadUserRequestException("x"), GraphQlApiErrorType.BAD_REQUEST,
                new NotFoundException("x"), GraphQlApiErrorType.BAD_REQUEST,
                new NotValidException("x"), GraphQlApiErrorType.BAD_REQUEST,
                new NullValueException("x"), GraphQlApiErrorType.BAD_REQUEST,
                new MismatchingMessageCorrelationException("m", "x"), GraphQlApiErrorType.BAD_REQUEST,
                new OptimisticLockingException("x"), GraphQlApiErrorType.CONFLICT);

        expected.forEach((ex, type) -> assertThat(GraphQlApiErrors.classify(ex))
                .as(ex.getClass().getName())
                .hasValue(type));
    }

    @Test
    void everythingElseIsUnexpected() {
        for (Throwable ex : new Throwable[] {
            new ProcessEngineException("select * from ACT_RU_EXECUTION where password = 'secret'"),
            new IllegalArgumentException("internal"),
            new IllegalStateException("internal"),
            new NullPointerException(),
            new UnsupportedOperationException("x")
        }) {
            assertThat(GraphQlApiErrors.classify(ex))
                    .as(ex.getClass().getName())
                    .isEqualTo(Optional.empty());
        }
    }

    @Test
    void aConflictHidesTheEnginesMessageAndAnUnexpectedErrorGetsAnId() {
        OptimisticLockingException conflict = new OptimisticLockingException("UPDATE ACT_RU_TASK secret-sql");

        assertThat(GraphQlApiErrors.message(conflict, GraphQlApiErrorType.CONFLICT))
                .isEqualTo("the data was changed concurrently by another operation, retry the operation");
        assertThat(GraphQlApiErrors.message(new GraphQlApiArgumentException("bad"), GraphQlApiErrorType.BAD_REQUEST))
                .isEqualTo("bad");
        assertThat(GraphQlApiErrors.logUnexpected(new ProcessEngineException("secret")))
                .matches("internal error, error id [0-9a-f-]{36} \\(see the server log\\)");
    }
}
