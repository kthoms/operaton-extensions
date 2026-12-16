/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.internal;

import io.github.kthoms.operaton.plugin.secretsprovider.SecretNotFoundException;
import io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Resolves a name: the cache first, then each provider in the configured order. The first provider that holds the
 * name wins; a provider that fails throws at once (the next one is not asked); when none holds it, a
 * {@link SecretNotFoundException} lists where the name was looked for.
 *
 * <p>A value read while the cache is invalidated is returned but not cached. Concurrent lookups of one name share
 * one provider call.
 *
 * <p>Thread-safe: the providers and the cache are.
 */
public final class SecretResolver {

    private final List<SecretProvider> providers;
    private final SecretCache cache;
    private final ConcurrentHashMap<String, CompletableFuture<String>> lookups = new ConcurrentHashMap<>();

    /**
     * Creates the resolver.
     *
     * @param providers the providers in lookup order; not empty
     * @param cache the cache
     */
    public SecretResolver(List<SecretProvider> providers, SecretCache cache) {
        this.providers = List.copyOf(providers);
        this.cache = cache;
    }

    /**
     * Resolves a secret.
     *
     * @param name the validated name
     * @return the non-empty value
     * @throws SecretNotFoundException when no provider holds it
     * @throws io.github.kthoms.operaton.plugin.secretsprovider.SecretsProviderException when a provider fails
     */
    public String resolve(SecretName name) {
        String cached = cache.get(name.value());
        if (cached != null) {
            return cached;
        }
        // one lookup per name at a time: concurrent misses wait for the lookup in flight instead of repeating it
        CompletableFuture<String> mine = new CompletableFuture<>();
        CompletableFuture<String> inFlight = lookups.putIfAbsent(name.value(), mine);
        if (inFlight != null) {
            return await(inFlight, name);
        }
        try {
            String value = lookUp(name);
            mine.complete(value);
            return value;
        } catch (RuntimeException | Error e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            lookups.remove(name.value(), mine);
        }
    }

    private String lookUp(SecretName name) {
        long generation = cache.generation();
        List<String> lookedAt = new ArrayList<>();
        for (SecretProvider provider : providers) {
            SecretProvider.Lookup lookup = provider.lookup(name);
            if (lookup.isFound()) {
                cache.put(name.value(), lookup.value(), generation);
                return lookup.value();
            }
            lookedAt.add(provider.id() + ": " + lookup.missingReason());
        }
        throw new SecretNotFoundException("Secret '" + name + "' was not found (" + String.join("; ", lookedAt) + ")");
    }

    /** How long a lookup waits for the same name's lookup on another thread. */
    static final Duration MAX_WAIT_FOR_LOOKUP = Duration.ofMinutes(2);

    private static String await(CompletableFuture<String> inFlight, SecretName name) {
        try {
            return inFlight.get(MAX_WAIT_FOR_LOOKUP.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new SecretsProviderException(
                    "Secret '" + name + "': the lookup of another thread did not finish within "
                            + MAX_WAIT_FOR_LOOKUP.toSeconds() + " s");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SecretsProviderException("Secret '" + name + "': interrupted while waiting for its lookup", e);
        } catch (ExecutionException e) {
            // a new exception for this thread, so that stack traces and suppressed exceptions are not shared
            Throwable cause = e.getCause();
            if (cause instanceof SecretNotFoundException notFound) {
                throw new SecretNotFoundException(notFound.getMessage());
            }
            throw new SecretsProviderException(
                    cause == null ? "Secret '" + name + "': the lookup failed" : cause.getMessage(), cause);
        }
    }

    /**
     * The provider ids in lookup order.
     *
     * @return the ids
     */
    public List<String> providerIds() {
        return providers.stream().map(SecretProvider::id).toList();
    }

    /**
     * The cache.
     *
     * @return the cache
     */
    public SecretCache cache() {
        return cache;
    }
}
