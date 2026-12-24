/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The one close path of the connector (an AWS connection's clients, the connections of a registry): a failing close
 * never leaves the resources after it open.
 */
class CloserTest {

    private final List<String> closed = new ArrayList<>();

    private AutoCloseable ok(String name) {
        return () -> closed.add(name);
    }

    private AutoCloseable failing(String name, Exception failure) {
        return () -> {
            closed.add(name);
            throw failure;
        };
    }

    @Test
    void everyResourceIsClosedTheFirstFailureIsThrownAndTheLaterOnesAreSuppressed() {
        IllegalStateException first = new IllegalStateException("first");
        IllegalArgumentException second = new IllegalArgumentException("second");

        Throwable thrown = catchThrowable(() -> Closer.closeAll(
                "test", Arrays.asList(ok("a"), failing("b", first), null, ok("c"), failing("d", second), ok("e"))));

        assertThat(closed).containsExactly("a", "b", "c", "d", "e");
        assertThat(thrown).isSameAs(first);
        assertThat(thrown.getSuppressed()).containsExactly(second);
    }

    @Test
    void aCheckedFailureIsWrappedAndNamesTheOwnerOnly() {
        IOException io = new IOException("secret-endpoint-detail");

        Throwable thrown = catchThrowable(() -> Closer.closeAll("AWS connection 'x'", List.of(failing("a", io))));

        assertThat(thrown).isInstanceOf(AwsKinesisException.class);
        assertThat(thrown.getMessage())
                .startsWith("closing AWS connection 'x' failed")
                .doesNotContain("secret-endpoint-detail");
        // the cause chain keeps the type for the stack trace, never the message
        java.io.StringWriter trace = new java.io.StringWriter();
        thrown.printStackTrace(new java.io.PrintWriter(trace));
        assertThat(trace.toString()).contains("IOException").doesNotContain("secret-endpoint-detail");
    }

    @Test
    void nothingIsThrownWhenEveryCloseSucceeds() {
        assertThatCode(() -> Closer.closeAll("test", List.of(ok("a"), ok("b")))).doesNotThrowAnyException();
        assertThat(closed).containsExactly("a", "b");
    }
}
