/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.operaton.bpm.engine.impl.interceptor.Command;
import org.operaton.bpm.engine.impl.interceptor.CommandInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Removes secret values from exceptions before the engine logs or stores them. Registered as a custom post command
 * interceptor: it runs inside the command context, so it sees the values resolved in the command, and its result is
 * what the engine logs when the command context closes ({@code ENGINE-16004}), what the job executor logs, and what a
 * failed job stores as exception message, stack trace and incident message.
 *
 * <p>An exception whose chain (causes, suppressed exceptions, {@code SQLException.getNextException()}) shows a secret
 * value resolved in this command, in its message, localized message or {@code toString()}, is replaced by a copy
 * of the chain with the same stack traces and every occurrence of the value replaced by {@code ***}: each exception
 * rebuilt as its own class where possible ({@link #rebuild}), otherwise as a {@link RedactedException} (a
 * {@code ProcessEngineException}) naming the original class. Only this command's values are compared, so a command
 * that resolved no secret passes every exception through unchanged and learns nothing. A
 * JUEL coercion error ({@code Cannot coerce '<value>' to java.lang.Long}) or a client exception that echoes a token
 * is the typical case. Every other exception passes through unchanged, with its type.
 *
 * <p>Thread-safe (immutable).
 */
public final class SecretRedactingInterceptor extends CommandInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(SecretRedactingInterceptor.class);

    /** Creates the interceptor. */
    public SecretRedactingInterceptor() {
        // stateless: the known secrets are those of the running command's session
    }

    @Override
    public <T> T execute(Command<T> command) {
        try {
            return next.execute(command);
        } catch (RuntimeException | Error e) {
            Throwable redacted = redact(e, knownSecrets());
            if (redacted == null) {
                throw e;
            }
            if (redacted instanceof Error error) {
                throw error;
            }
            throw (RuntimeException) redacted;
        }
    }

    /** Only the values resolved in this command: a command that resolved nothing passes its exceptions unchanged. */
    private static Collection<String> knownSecrets() {
        return new LinkedHashSet<>(LeakGuard.resolvedInThisCommand().keySet());
    }

    /**
     * A redacted copy of {@code failure}, or {@code null} when nothing in its chain shows a secret. The copy of an
     * {@code Error} or {@code RuntimeException} is of the same class when the class can be rebuilt (see
     * {@link #rebuild}), otherwise a {@link RedactedException}.
     *
     * @param failure the exception or error
     * @param secrets the secret values
     * @return the copy, or {@code null}
     */
    static Throwable redact(Throwable failure, Collection<String> secrets) {
        if (secrets.isEmpty() || !mentionsSecret(failure, secrets, new ArrayList<>())) {
            return null;
        }
        return copy(failure, secrets);
    }

    private static boolean mentionsSecret(Throwable failure, Collection<String> secrets, List<Throwable> seen) {
        for (Throwable t = failure; t != null && !seen.contains(t); t = t.getCause()) {
            seen.add(t);
            Throwable current = t;
            if (secrets.stream().anyMatch(secret -> texts(current).anyMatch(text -> text.contains(secret)))) {
                return true;
            }
            if (t instanceof SQLException sql
                    && sql.getNextException() != null
                    && mentionsSecret(sql.getNextException(), secrets, seen)) {
                return true;
            }
            for (Throwable suppressed : t.getSuppressed()) {
                if (mentionsSecret(suppressed, secrets, seen)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Every text an exception shows: its message, its localized message and its toString (what loggers print). */
    private static Stream<String> texts(Throwable t) {
        return Stream.of(t.getMessage(), t.getLocalizedMessage(), t.toString()).filter(Objects::nonNull);
    }

    private static Throwable copy(Throwable failure, Collection<String> secrets) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable t = failure; t != null && !chain.contains(t); t = t.getCause()) {
            chain.add(t);
        }
        Throwable cause = null;
        for (int i = chain.size() - 1; i >= 0; i--) {
            Throwable original = chain.get(i);
            String scrubbed = scrub(shownText(original), secrets);
            Throwable copy = rebuild(original.getClass(), scrubbed + REDACTED, cause, secrets);
            if (copy == null) {
                copy = new RedactedException(original.getClass().getName(), scrubbed, cause);
            }
            copy.setStackTrace(original.getStackTrace());
            for (Throwable suppressed : original.getSuppressed()) {
                copy.addSuppressed(copy(suppressed, secrets));
            }
            if (original instanceof SQLException sql && sql.getNextException() != null) {
                copy.addSuppressed(copy(sql.getNextException(), secrets));
            }
            cause = copy;
        }
        return cause;
    }

    /** Appended to the message of a rebuilt exception, so that logs and incidents show that something was removed. */
    static final String REDACTED = " [secret value redacted]";

    /**
     * Builds an exception of the original class with the scrubbed message, so that code that depends on the type
     * keeps working ({@code OptimisticLockingException} for the job executor, {@code NotFoundException},
     * {@code NullValueException}, {@code BadUserRequestException} and {@code AuthorizationException} for the REST
     * status). It uses a public {@code (String, Throwable)} constructor, or a public {@code (String)} constructor and
     * {@code initCause}. Fields beyond the message (the missing authorizations of an {@code AuthorizationException},
     * say) are not carried over.
     *
     * @return the copy, or {@code null} when the class has no such constructor or its message would still show a
     *     secret (a constructor that formats its argument): the caller then uses a {@link RedactedException}
     */
    static Throwable rebuild(
            Class<? extends Throwable> type, String message, Throwable cause, Collection<String> secrets) {
        Throwable copy = null;
        try {
            copy = type.getConstructor(String.class, Throwable.class).newInstance(message, cause);
        } catch (ReflectiveOperationException | RuntimeException noSuchConstructor) {
            LOG.trace("{} has no usable (String, Throwable) constructor", type.getName());
        }
        if (copy == null) {
            try {
                copy = type.getConstructor(String.class).newInstance(message);
                if (cause != null) {
                    copy.initCause(cause);
                }
            } catch (ReflectiveOperationException | RuntimeException noSuchConstructor) {
                // includes initCause on a constructor that set a cause itself (IllegalStateException)
                LOG.trace("{} has no usable (String) constructor", type.getName());
                return null;
            }
        }
        if (copy.getClass() != type || copy.getCause() != cause || mentionsSecret(copy, secrets, new ArrayList<>())) {
            return null;
        }
        return copy;
    }

    /** The localized message when it differs from the message (it may be what was logged), otherwise the message. */
    private static String shownText(Throwable t) {
        String message = t.getMessage();
        String localized = t.getLocalizedMessage();
        return localized != null && !localized.equals(message) ? localized : message;
    }

    private static String scrub(String message, Collection<String> secrets) {
        if (message == null) {
            return null;
        }
        String scrubbed = message;
        for (String secret : secrets) {
            scrubbed = scrubbed.replace(secret, "***");
        }
        return scrubbed;
    }
}
