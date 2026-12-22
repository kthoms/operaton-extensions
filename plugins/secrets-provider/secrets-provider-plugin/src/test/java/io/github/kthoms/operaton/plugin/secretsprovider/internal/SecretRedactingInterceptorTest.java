/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.AuthorizationException;
import org.operaton.bpm.engine.BadUserRequestException;
import org.operaton.bpm.engine.OptimisticLockingException;
import org.operaton.bpm.engine.exception.NotFoundException;
import org.operaton.bpm.engine.exception.NullValueException;

/** A redacted exception keeps its class where the engine or the REST API depends on it. */
class SecretRedactingInterceptorTest {

    private static final List<String> SECRETS = List.of("s3cr3t-token-value");

    @Test
    void theClassesTheEngineDependsOnAreKept() {
        for (RuntimeException original : List.of(
                new OptimisticLockingException("row changed by s3cr3t-token-value"),
                new NotFoundException("no task s3cr3t-token-value"),
                new NullValueException("missing s3cr3t-token-value"),
                new BadUserRequestException("bad s3cr3t-token-value"),
                new AuthorizationException("denied for s3cr3t-token-value"))) {
            Throwable redacted = SecretRedactingInterceptor.redact(original, SECRETS);

            assertThat(redacted).isExactlyInstanceOf(original.getClass());
            assertThat(redacted.getMessage())
                    .contains("***")
                    .endsWith(SecretRedactingInterceptor.REDACTED)
                    .doesNotContain("s3cr3t-token-value");
            assertThat(redacted.getStackTrace()).isEqualTo(original.getStackTrace());
        }
    }

    @Test
    void causesKeepTheirClassesToo() {
        IllegalStateException original =
                new IllegalStateException("call failed", new IOException("echo s3cr3t-token-value"));

        Throwable redacted = SecretRedactingInterceptor.redact(original, SECRETS);

        assertThat(redacted).isExactlyInstanceOf(IllegalStateException.class);
        assertThat(redacted.getCause()).isExactlyInstanceOf(IOException.class);
        assertThat(redacted.getCause().getMessage()).isEqualTo("echo ***" + SecretRedactingInterceptor.REDACTED);
    }

    @Test
    void aClassWithoutAMessageConstructorBecomesARedactedException() {
        RuntimeException original = new NoMessageConstructor("value s3cr3t-token-value");

        Throwable redacted = SecretRedactingInterceptor.redact(original, SECRETS);

        assertThat(redacted).isExactlyInstanceOf(RedactedException.class);
        assertThat(((RedactedException) redacted).getOriginalClassName())
                .isEqualTo(NoMessageConstructor.class.getName());
        assertThat(redacted.getMessage()).doesNotContain("s3cr3t-token-value");
    }

    @Test
    void anExceptionWithoutASecretIsNotCopied() {
        assertThat(SecretRedactingInterceptor.redact(new IllegalStateException("plain"), SECRETS))
                .isNull();
    }

    /** Only a constructor that formats its own message. */
    static final class NoMessageConstructor extends RuntimeException {
        private static final long serialVersionUID = 1L;

        NoMessageConstructor(String detail) {
            super(detail);
        }
    }
}
