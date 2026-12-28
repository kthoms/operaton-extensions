/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
/**
 * Typed client for the Operaton REST API (Operaton 1.0 to 2.2), generated from Operaton's OpenAPI document.
 *
 * <p>The classes in this package are written by hand: {@link io.github.kthoms.operaton.client.javarest.OperatonClientConfig}
 * builds a configured {@code ApiClient} (base URL, authentication, timeouts),
 * {@link io.github.kthoms.operaton.client.javarest.OperatonRestApi} names the REST API version and the Operaton minors the
 * client is verified with, {@link io.github.kthoms.operaton.client.javarest.OperatonDates} converts dates to and from the one
 * form the engine reads, and {@link io.github.kthoms.operaton.client.javarest.BinaryContent} carries files in both directions.
 * {@link io.github.kthoms.operaton.client.javarest.HttpExchange} sends one request and reads its answer (for the one thing the
 * generated operations cannot do, a deployment of several files).
 * {@code ApiClient}, {@code ApiException}, {@code ApiResponse} and {@code Pair} here, the operation classes in {@code .api} and the data types in {@code .model} are generated
 * during the build and are not part of the sources.
 */
package io.github.kthoms.operaton.client.javarest;
