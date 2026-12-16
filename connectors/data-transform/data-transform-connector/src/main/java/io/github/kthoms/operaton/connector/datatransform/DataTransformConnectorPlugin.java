/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform;

import io.github.kthoms.operaton.connector.datatransform.connector.DataTransformConnector;
import io.github.kthoms.operaton.connector.datatransform.connector.DataTransformDelegate;
import io.github.kthoms.operaton.connector.datatransform.internal.ConnectSupport;
import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformService;
import io.github.kthoms.operaton.connector.datatransform.transform.ExpressionSource;
import io.github.kthoms.operaton.connector.datatransform.transform.Settings;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the data transformations of one engine: the limits, the expression sources,
 * the {@code data-transform} connector and the {@link DataTransformDelegate}.
 *
 * <pre>{@code
 * DataTransformConnectorPlugin transform = new DataTransformConnectorPlugin();
 * transform.setMaxEvaluationTimeMillis(2_000);
 * configuration.getProcessEnginePlugins().add(transform);   // next to ConnectProcessEnginePlugin, any order
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${dataTransform}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps one connector instance per JVM, but
 * the {@code data-transform} connector looks the plugin up in the engine that runs the call, so every engine of a JVM
 * has its own limits; an engine without the plugin gets the default limits. Properties are plain setters of text and
 * primitive types, for XML configuration. The configuration is validated when the service is first requested, which
 * {@code preInit} does: an invalid limit stops the engine from starting. The configuration is frozen from then on: a
 * setter called after the service was created throws an {@link IllegalStateException}. Thread-safe after
 * configuration.
 */
public class DataTransformConnectorPlugin extends AbstractProcessEnginePlugin {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "dataTransform";

    private static final Logger LOG = LoggerFactory.getLogger(DataTransformConnectorPlugin.class);

    private long maxInputBytes = Settings.DEFAULT_MAX_INPUT_BYTES;
    private long maxOutputBytes = Settings.DEFAULT_MAX_OUTPUT_BYTES;
    private int maxExpressionBytes = Settings.DEFAULT_MAX_EXPRESSION_BYTES;
    private long maxEvaluationTimeMillis = Settings.DEFAULT_MAX_EVALUATION_MILLIS;
    private int maxRecursionDepth = Settings.DEFAULT_MAX_RECURSION_DEPTH;
    private int stringVariableLimit = Settings.DEFAULT_STRING_VARIABLE_LIMIT;
    private String expressionSources = "inline,deployment";
    private boolean registerDelegateBean = true;

    private DataTransformService service;
    private DataTransformDelegate delegate;

    /** The largest input document in bytes (UTF-8 for text); default 5 MiB. */
    public synchronized void setMaxInputBytes(long maxInputBytes) {
        checkNotFrozen();
        this.maxInputBytes = maxInputBytes;
    }

    /** The largest result in bytes (UTF-8 of its text or JSON); default 5 MiB. */
    public synchronized void setMaxOutputBytes(long maxOutputBytes) {
        checkNotFrozen();
        this.maxOutputBytes = maxOutputBytes;
    }

    /** The largest expression, pointer or stylesheet in bytes; default 256 KiB. */
    public synchronized void setMaxExpressionBytes(int maxExpressionBytes) {
        checkNotFrozen();
        this.maxExpressionBytes = maxExpressionBytes;
    }

    /** The longest evaluation in milliseconds; default 10000, at most one hour. */
    public synchronized void setMaxEvaluationTimeMillis(long maxEvaluationTimeMillis) {
        checkNotFrozen();
        this.maxEvaluationTimeMillis = maxEvaluationTimeMillis;
    }

    /** The deepest nesting of evaluation steps of a JSONata expression; default 250, at most 1000. */
    public synchronized void setMaxRecursionDepth(int maxRecursionDepth) {
        checkNotFrozen();
        this.maxRecursionDepth = maxRecursionDepth;
    }

    /**
     * The longest result text stored as a string variable; default 2000 (the width of the text column on Oracle), at
     * most 4000. A longer text is stored as a JSON object value (needs Spin JSON).
     */
    public synchronized void setStringVariableLimit(int stringVariableLimit) {
        checkNotFrozen();
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * Where expressions and stylesheets may come from: a comma-separated list of {@code inline} (written in the process
     * model), {@code deployment} (a resource of the running process definition's deployment) and {@code variable} (a
     * process variable; opt-in, because whoever can set a process variable can then supply the expression). Default
     * {@code inline,deployment}.
     */
    public synchronized void setExpressionSources(String expressionSources) {
        checkNotFrozen();
        this.expressionSources = expressionSources;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring).
     */
    public synchronized void setRegisterDelegateBean(boolean registerDelegateBean) {
        checkNotFrozen();
        this.registerDelegateBean = registerDelegateBean;
    }

    /**
     * The configured service; created and validated on first use.
     *
     * @throws IllegalArgumentException when a limit or the expression sources are invalid (the plugin stays unfrozen,
     *     so the configuration can be corrected)
     */
    public synchronized DataTransformService getService() {
        if (service == null) {
            service = new DataTransformService(new Settings(
                    maxInputBytes,
                    maxOutputBytes,
                    maxExpressionBytes,
                    maxEvaluationTimeMillis,
                    maxRecursionDepth,
                    stringVariableLimit,
                    parseSources(expressionSources)));
        }
        return service;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link DataTransformDelegate}. */
    public synchronized DataTransformDelegate getDelegate() {
        if (delegate == null) {
            delegate = new DataTransformDelegate(getService());
        }
        return delegate;
    }

    static Set<ExpressionSource> parseSources(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(
                    "expressionSources must name at least one of inline, deployment, variable");
        }
        Set<ExpressionSource> sources = EnumSet.noneOf(ExpressionSource.class);
        for (String name : text.split(",", -1)) {
            sources.add(ExpressionSource.parse(name));
        }
        return sources;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getService();
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare a bean '{}' of type {} there",
                        DELEGATE_BEAN,
                        DataTransformDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(DELEGATE_BEAN, getDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        if (!ConnectSupport.available()) {
            LOG.info(
                    "Operaton Connect is not on the class path: the {} connector is not available",
                    DataTransformConnector.ID);
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The data-transform connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), getDelegate() or the engine start");
        }
    }
}
