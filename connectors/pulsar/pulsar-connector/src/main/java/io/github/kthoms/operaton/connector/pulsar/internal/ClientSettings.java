/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pulsar.internal;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.apache.pulsar.client.api.AuthenticationFactory;
import org.apache.pulsar.client.api.ClientBuilder;
import org.apache.pulsar.client.api.PulsarClient;
import org.apache.pulsar.client.api.PulsarClientException;
import org.apache.pulsar.client.impl.conf.ClientConfigurationData;

/** Creation of the Pulsar client and validation of pass-through configuration keys. Not API. */
public final class ClientSettings {

    private ClientSettings() {}

    /**
     * Creates a client. {@code clientProperties} are field names of Pulsar's client configuration (for example
     * {@code tlsTrustCertsFilePath}, {@code operationTimeoutMs}); an unknown name is an error, not ignored.
     *
     * @param serviceUrl {@code pulsar://} or {@code pulsar+ssl://} (or {@code http(s)://}) URL, required
     * @param authToken a JWT for token authentication, may be {@code null}; never logged
     * @param clientProperties further client configuration
     * @param defaultOperationTimeoutMillis the operation timeout unless {@code clientProperties} sets one
     * @throws IllegalArgumentException for a missing service URL or an unknown property
     * @throws PulsarClientException when the client cannot be created
     */
    public static PulsarClient createClient(
            String serviceUrl, String authToken, Map<String, ?> clientProperties, long defaultOperationTimeoutMillis)
            throws PulsarClientException {
        if (serviceUrl == null || serviceUrl.isBlank()) {
            throw new IllegalArgumentException("Pulsar connector: serviceUrl is required");
        }
        requireKnown(ClientConfigurationData.class, clientProperties.keySet(), "client");
        if (clientProperties.containsKey("serviceUrl")) {
            throw new IllegalArgumentException(
                    "Pulsar client property 'serviceUrl' is set by the serviceUrl setting and cannot be configured");
        }
        if (authToken != null
                && !authToken.isBlank()
                && clientProperties.keySet().stream().anyMatch(key -> key.startsWith("auth"))) {
            throw new IllegalArgumentException(
                    "Pulsar connector: authToken cannot be combined with the client properties "
                            + clientProperties.keySet().stream()
                                    .filter(key -> key.startsWith("auth"))
                                    .sorted()
                                    .toList());
        }
        Map<String, Object> config = new HashMap<>(clientProperties);
        config.putIfAbsent("operationTimeoutMs", defaultOperationTimeoutMillis);
        ClientBuilder builder = PulsarClient.builder().loadConf(config).serviceUrl(serviceUrl);
        if (authToken != null && !authToken.isBlank()) {
            builder.authentication(AuthenticationFactory.token(authToken));
        }
        return builder.build();
    }

    /**
     * Rejects configuration names that are not fields of the given Pulsar configuration class: Pulsar itself would
     * ignore them.
     *
     * @throws IllegalArgumentException naming the unknown properties
     */
    public static void requireKnown(Class<?> configurationClass, Set<String> names, String what) {
        Set<String> known = new TreeSet<>();
        for (Field field : configurationClass.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && !field.isSynthetic()) {
                known.add(field.getName());
            }
        }
        Set<String> unknown = new TreeSet<>(names);
        unknown.removeAll(known);
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Pulsar %s properties %s are not known; the names are the fields of %s"
                    .formatted(what, unknown, configurationClass.getSimpleName()));
        }
    }
}
