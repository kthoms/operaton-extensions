/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import graphql.ExecutionInput;
import graphql.ExecutionResult;
import graphql.GraphQL;
import graphql.execution.instrumentation.Instrumentation;
import graphql.schema.idl.RuntimeWiring;
import graphql.schema.idl.SchemaGenerator;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.QueryLimits;
import io.github.kthoms.operaton.plugin.graphqlapi.internal.Wiring;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Exposes the engine as a GraphQL API. Register the plugin with the engine and either execute
 * operations through {@link #execute(String, Map, String, AuthenticatedUser)} or, in a host with its own
 * GraphQL server, take the schema ({@link #schemaResources()}) and {@link #configureWiring}.
 *
 * <p>Every operation runs as the {@link AuthenticatedUser} in its GraphQL context
 * ({@link GraphQlContextKeys#AUTHENTICATED_USER}); an operation without one fails. The engine's
 * authorization decides what that user may see, so the engine must have it enabled
 * ({@code authorizationEnabled}): the plugin refuses to start otherwise, unless
 * {@link #setAllowWithoutAuthorization(boolean)} is set. The plugin has no security of its own: whoever can
 * reach the API with a user id can act as that user, so the host must authenticate the caller first.
 *
 * <p>Thread safety: the plugin is immutable after the engine is built and may serve any number of
 * concurrent operations.
 */
public class GraphQlApiPlugin extends AbstractProcessEnginePlugin {

    private static final Logger LOG = LoggerFactory.getLogger(GraphQlApiPlugin.class);

    private int defaultPageSize = GraphQlApiSettings.DEFAULT_PAGE_SIZE;
    private int maxPageSize = GraphQlApiSettings.MAX_PAGE_SIZE;
    private int maxQueryDepth = GraphQlApiSettings.MAX_QUERY_DEPTH;
    private int maxQueryComplexity = GraphQlApiSettings.MAX_QUERY_COMPLEXITY;
    private Set<String> allowedObjectTypes = Set.of();
    private boolean allowWithoutAuthorization;

    private final AtomicReference<ProcessEngine> engine = new AtomicReference<>();
    private volatile GraphQL graphQl;

    public void setDefaultPageSize(int defaultPageSize) {
        this.defaultPageSize = defaultPageSize;
    }

    public void setMaxPageSize(int maxPageSize) {
        this.maxPageSize = maxPageSize;
    }

    public void setMaxQueryDepth(int maxQueryDepth) {
        this.maxQueryDepth = maxQueryDepth;
    }

    public void setMaxQueryComplexity(int maxQueryComplexity) {
        this.maxQueryComplexity = maxQueryComplexity;
    }

    /**
     * The class names ({@code objectTypeName}) an OBJECT variable may be set with through the API. Empty (the
     * default) rejects OBJECT input; Java serialization is never accepted.
     */
    public void setAllowedObjectTypes(Set<String> allowedObjectTypes) {
        this.allowedObjectTypes = Set.copyOf(allowedObjectTypes);
    }

    /**
     * {@link #setAllowedObjectTypes} for {@code bpm-platform.xml}, which can only pass text (the engine converts only
     * int, long, float and boolean properties): a comma-separated list of class names.
     */
    public void setAllowedObjectTypesCsv(String csv) {
        setAllowedObjectTypes(Set.copyOf(PropertyText.csv("allowedObjectTypesCsv", csv)));
    }

    /**
     * Lets the plugin start on an engine with authorization disabled. Then every authenticated user can read
     * and change everything; leave it off unless the API is only reachable by fully trusted callers.
     */
    public void setAllowWithoutAuthorization(boolean allowWithoutAuthorization) {
        this.allowWithoutAuthorization = allowWithoutAuthorization;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        settings(); // refuse invalid limits before the engine starts
        if (configuration != null) {
            requireAuthorization(configuration.isAuthorizationEnabled(), configuration.getProcessEngineName());
        }
    }

    private void requireAuthorization(boolean authorizationEnabled, String engineName) {
        if (authorizationEnabled) {
            return;
        }
        if (!allowWithoutAuthorization) {
            throw new IllegalStateException("Engine '" + engineName + "' has authorization disabled: every"
                    + " authenticated GraphQL user could read and change everything. Enable the engine's"
                    + " authorization (authorizationEnabled=true) or, if the API is only reachable by fully"
                    + " trusted callers, set allowWithoutAuthorization=true on the GraphQlApiPlugin"
                    + " (operaton.extensions.plugin.graphql-api.allow-without-authorization=true).");
        }
        LOG.warn(
                "Engine '{}' has authorization disabled and allowWithoutAuthorization is set: every authenticated"
                        + " GraphQL user can read and change everything.",
                engineName);
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        if (!engine.compareAndSet(null, processEngine)) {
            throw new IllegalStateException("GraphQlApiPlugin is registered with more than one engine");
        }
        requireAuthorization(
                processEngine.getProcessEngineConfiguration().isAuthorizationEnabled(), processEngine.getName());
    }

    /** The limits configured on this plugin. */
    public GraphQlApiSettings settings() {
        return new GraphQlApiSettings(
                defaultPageSize, maxPageSize, maxQueryDepth, maxQueryComplexity, allowedObjectTypes);
    }

    /**
     * The depth and complexity limits as graphql-java instrumentation. {@link #graphQl()} applies it; a host
     * with its own GraphQL server must register it as well.
     */
    public Instrumentation instrumentation() {
        return QueryLimits.instrumentation(settings());
    }

    /** The engine this plugin was built into. */
    public ProcessEngine engine() {
        ProcessEngine e = engine.get();
        if (e == null) {
            throw new IllegalStateException("GraphQlApiPlugin is not part of a built engine yet");
        }
        return e;
    }

    /** Classpath locations of the schema files, in dependency-free order. */
    public static java.util.List<String> schemaResources() {
        return Wiring.SCHEMA_RESOURCES;
    }

    /** Adds the scalars and the data fetchers of this API to a runtime wiring. */
    public RuntimeWiring.Builder configureWiring(RuntimeWiring.Builder builder) {
        return Wiring.configure(builder, this::engine, settings());
    }

    /** Executes one operation as {@code user}. */
    public ExecutionResult execute(
            String query, Map<String, Object> variables, String operationName, AuthenticatedUser user) {
        ExecutionInput input = ExecutionInput.newExecutionInput()
                .query(query)
                .variables(variables == null ? Map.of() : variables)
                .operationName(operationName)
                .graphQLContext(Map.of(GraphQlContextKeys.AUTHENTICATED_USER, user))
                .build();
        return graphQl().execute(input);
    }

    /** The standalone graphql-java instance, built on first use. */
    public GraphQL graphQl() {
        GraphQL g = graphQl;
        if (g == null) {
            synchronized (this) {
                g = graphQl;
                if (g == null) {
                    g = GraphQL.newGraphQL(new SchemaGenerator()
                                    .makeExecutableSchema(
                                            Wiring.typeRegistry(),
                                            configureWiring(RuntimeWiring.newRuntimeWiring())
                                                    .build()))
                            .instrumentation(instrumentation())
                            .defaultDataFetcherExceptionHandler(new GraphQlApiExceptionHandler())
                            .build();
                    graphQl = g;
                }
            }
        }
        return g;
    }
}
