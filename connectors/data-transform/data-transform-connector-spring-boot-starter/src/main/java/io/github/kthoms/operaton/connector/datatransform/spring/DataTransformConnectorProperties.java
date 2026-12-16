/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.spring;

import io.github.kthoms.operaton.connector.datatransform.transform.ExpressionSource;
import io.github.kthoms.operaton.connector.datatransform.transform.Settings;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties under {@code operaton.extensions.connector.data-transform}. */
@ConfigurationProperties("operaton.extensions.connector.data-transform")
public class DataTransformConnectorProperties {

    /** Whether the data transform connector is configured. */
    private boolean enabled = true;

    /** The largest input document. */
    private DataSize maxInputSize = DataSize.ofBytes(Settings.DEFAULT_MAX_INPUT_BYTES);

    /** The largest result. */
    private DataSize maxOutputSize = DataSize.ofBytes(Settings.DEFAULT_MAX_OUTPUT_BYTES);

    /** The largest expression, pointer or stylesheet. */
    private DataSize maxExpressionSize = DataSize.ofBytes(Settings.DEFAULT_MAX_EXPRESSION_BYTES);

    /** The longest evaluation, between 1 millisecond and one hour. */
    private Duration maxEvaluationTime = Duration.ofMillis(Settings.DEFAULT_MAX_EVALUATION_MILLIS);

    /** The deepest nesting of evaluation steps of a JSONata expression, 1 to 1000. */
    private int maxRecursionDepth = Settings.DEFAULT_MAX_RECURSION_DEPTH;

    /**
     * The longest result text stored as a string variable, 1 to 4000 (2000 is the width of the column on Oracle, 4000
     * on the other databases); a longer text is stored as a JSON object value (needs Spin JSON).
     */
    private int stringVariableLimit = Settings.DEFAULT_STRING_VARIABLE_LIMIT;

    /**
     * Where expressions and stylesheets may come from: INLINE (the process model), DEPLOYMENT (a resource of the
     * deployment of the running process definition) and VARIABLE (a process variable; opt-in, because whoever can set
     * a process variable can then supply the expression).
     */
    private Set<ExpressionSource> expressionSources = EnumSet.copyOf(Settings.DEFAULT_EXPRESSION_SOURCES);

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public DataSize getMaxInputSize() {
        return maxInputSize;
    }

    public void setMaxInputSize(DataSize maxInputSize) {
        this.maxInputSize = maxInputSize;
    }

    public DataSize getMaxOutputSize() {
        return maxOutputSize;
    }

    public void setMaxOutputSize(DataSize maxOutputSize) {
        this.maxOutputSize = maxOutputSize;
    }

    public DataSize getMaxExpressionSize() {
        return maxExpressionSize;
    }

    public void setMaxExpressionSize(DataSize maxExpressionSize) {
        this.maxExpressionSize = maxExpressionSize;
    }

    public Duration getMaxEvaluationTime() {
        return maxEvaluationTime;
    }

    public void setMaxEvaluationTime(Duration maxEvaluationTime) {
        this.maxEvaluationTime = maxEvaluationTime;
    }

    public int getMaxRecursionDepth() {
        return maxRecursionDepth;
    }

    public void setMaxRecursionDepth(int maxRecursionDepth) {
        this.maxRecursionDepth = maxRecursionDepth;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Set<ExpressionSource> getExpressionSources() {
        return expressionSources;
    }

    public void setExpressionSources(Set<ExpressionSource> expressionSources) {
        this.expressionSources = expressionSources;
    }
}
