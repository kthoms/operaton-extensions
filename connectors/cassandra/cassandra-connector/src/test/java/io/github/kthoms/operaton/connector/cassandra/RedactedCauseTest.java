/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.datastax.oss.driver.api.core.CqlSession;
import io.github.kthoms.operaton.connector.cassandra.connect.CassandraConnector;
import io.github.kthoms.operaton.connector.cassandra.connect.CassandraRequest;
import io.github.kthoms.operaton.connector.cassandra.internal.RedactedCause;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.util.AbstractMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Where the connector wraps an exception whose message can quote a value, the cause is kept as a redacted stand-in: the
 * complete stack trace text (the messages of the whole cause chain included) holds none of the hostile values.
 */
class RedactedCauseTest {

    private static final String HOSTILE = "HOSTILE-<script>-${jndi}-secret";

    private static String trace(Throwable thrown) {
        StringWriter text = new StringWriter();
        thrown.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    // ------------------------------------------------------------------ RedactedCause.of

    @Test
    void aRedactedCauseKeepsOnlyTheClassNamesOfTheChainAndTheStackFrames() {
        Exception original = new IllegalStateException(HOSTILE, new IllegalArgumentException(HOSTILE));

        RedactedCause redacted = RedactedCause.of(original);

        assertThat(redacted.getMessage()).isEqualTo("java.lang.IllegalStateException");
        assertThat(redacted.getCause().getMessage()).isEqualTo("java.lang.IllegalArgumentException");
        assertThat(redacted.getStackTrace()).isEqualTo(original.getStackTrace());
        assertThat(redacted.getCause().getStackTrace())
                .isEqualTo(original.getCause().getStackTrace());
        assertThat(trace(redacted)).doesNotContain("HOSTILE").doesNotContain("jndi");
    }

    @Test
    void aSuppressedExceptionIsNotCopied() {
        Exception original = new IllegalStateException("outer");
        original.addSuppressed(new IllegalArgumentException(HOSTILE));

        RedactedCause redacted = RedactedCause.of(original);

        assertThat(redacted.getSuppressed()).isEmpty();
        assertThat(trace(redacted)).doesNotContain("HOSTILE");
    }

    @Test
    void aCycleInTheCauseChainEndsCleanly() {
        Exception a = new IllegalStateException(HOSTILE);
        Exception b = new IllegalArgumentException(HOSTILE);
        a.initCause(b);
        b.initCause(a);

        RedactedCause redacted = RedactedCause.of(a);

        assertThat(redacted.getMessage()).isEqualTo("java.lang.IllegalStateException");
        assertThat(redacted.getCause().getMessage()).isEqualTo("java.lang.IllegalArgumentException");
        assertThat(redacted.getCause().getCause()).isNull();
        assertThat(trace(redacted)).doesNotContain("HOSTILE");
    }

    @Test
    void aVeryDeepCauseChainIsCutAtSixteenLinksWithoutAStackOverflow() {
        Throwable deepest = new IllegalStateException(HOSTILE);
        for (int i = 0; i < 10_000; i++) {
            deepest = new IllegalStateException(HOSTILE, deepest);
        }

        RedactedCause redacted = RedactedCause.of(deepest);

        int links = 0;
        for (Throwable t = redacted; t != null; t = t.getCause()) {
            links++;
        }
        assertThat(links).isEqualTo(16);
        assertThat(trace(redacted)).doesNotContain("HOSTILE");
    }

    @Test
    void noExceptionGivesNoCause() {
        assertThat(RedactedCause.of(null)).isNull();
    }

    // ------------------------------------------------------------------ CassandraOperations.execute catch-all

    /** A session that is never used by the paths under test: any call on it fails loudly. */
    private static CqlSession unusedSession() {
        return (CqlSession) Proxy.newProxyInstance(
                RedactedCauseTest.class.getClassLoader(), new Class<?>[] {CqlSession.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "close":
                            return null;
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        case "toString":
                            return "unusedSession";
                        default:
                            throw new UnsupportedOperationException("not implemented: " + method.getName());
                    }
                });
    }

    /** Parameter values whose every read throws a runtime exception that quotes a value, as a failing codec would. */
    private static Map<String, Object> hostileParameters() {
        return new AbstractMap<>() {
            @Override
            public Set<Entry<String, Object>> entrySet() {
                throw new IllegalStateException(HOSTILE, new IllegalArgumentException(HOSTILE));
            }
        };
    }

    @Test
    void anUnexpectedFailureOfACallKeepsOnlyARedactedCauseAndNamesOperationConnectionAndKind() {
        try (CassandraSessionRegistry registry =
                new CassandraSessionRegistry(Map.of(), Map.of("default", unusedSession()))) {
            CassandraOperations operations = new CassandraOperations(registry);

            assertThatThrownBy(() -> operations.execute(
                            CassandraOperation.EXECUTE,
                            Map.of("statement", "UPDATE t SET a = 1 WHERE id = 1"),
                            new CassandraParameters.Lookup(hostileParameters(), name -> false, name -> null)))
                    .isExactlyInstanceOf(CassandraConnectorException.class)
                    .hasMessage("cassandra-execute on connection 'default' failed (IllegalStateException);"
                            + " the cause is in the debug log of " + CassandraOperations.class.getName())
                    .satisfies(e -> {
                        assertThat(e.getCause()).isInstanceOf(RedactedCause.class);
                        assertThat(e.getCause().getMessage()).isEqualTo("java.lang.IllegalStateException");
                        assertThat(e.getCause().getCause().getMessage())
                                .isEqualTo("java.lang.IllegalArgumentException");
                        assertThat(trace(e)).doesNotContain("HOSTILE").doesNotContain("jndi");
                    });
        }
    }

    // ------------------------------------------------------------------ CassandraConnector, checked exception

    @Test
    void aCheckedExceptionOfARequestInterceptorKeepsOnlyARedactedCause() {
        CassandraConnector connector = new CassandraConnector(CassandraOperation.EXECUTE);
        connector.addRequestInterceptor(invocation -> {
            throw new IOException(HOSTILE, new IOException(HOSTILE));
        });
        CassandraRequest request = connector.createRequest();
        request.setRequestParameter("statement", "UPDATE t SET a = 1 WHERE id = 1");

        assertThatThrownBy(() -> connector.execute(request))
                .isExactlyInstanceOf(CassandraConnectorException.class)
                .hasMessage("Connector cassandra-execute failed (IOException)")
                .satisfies(e -> {
                    assertThat(e.getCause()).isInstanceOf(RedactedCause.class);
                    assertThat(e.getCause().getMessage()).isEqualTo("java.io.IOException");
                    assertThat(e.getCause().getCause().getMessage()).isEqualTo("java.io.IOException");
                    assertThat(trace(e)).doesNotContain("HOSTILE").doesNotContain("jndi");
                });
    }
}
