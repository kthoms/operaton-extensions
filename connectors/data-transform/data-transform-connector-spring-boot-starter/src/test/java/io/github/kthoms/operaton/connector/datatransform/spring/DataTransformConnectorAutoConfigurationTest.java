/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.datatransform.DataTransformConnectorPlugin;
import io.github.kthoms.operaton.connector.datatransform.connector.DataTransformDelegate;
import io.github.kthoms.operaton.connector.datatransform.transform.DataTransformService;
import io.github.kthoms.operaton.connector.datatransform.transform.ExpressionSource;
import io.github.kthoms.operaton.connector.datatransform.transform.Settings;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Auto-configuration and property binding; no engine is needed. */
class DataTransformConnectorAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataTransformConnectorAutoConfiguration.class));

    @Test
    void defaultsAreAppliedWithoutAnyProperty() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(DataTransformConnectorPlugin.class);
            assertThat(context.getBean("dataTransform")).isInstanceOf(DataTransformDelegate.class);
            assertThat(context.getBean(DataTransformService.class).settings()).isEqualTo(Settings.defaults());
        });
    }

    @Test
    void propertiesAreBoundOntoTheService() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.data-transform.max-input-size=2MB",
                        "operaton.extensions.connector.data-transform.max-output-size=3MB",
                        "operaton.extensions.connector.data-transform.max-expression-size=64KB",
                        "operaton.extensions.connector.data-transform.max-evaluation-time=2s",
                        "operaton.extensions.connector.data-transform.max-recursion-depth=77",
                        "operaton.extensions.connector.data-transform.string-variable-limit=4000",
                        "operaton.extensions.connector.data-transform.expression-sources=variable,deployment")
                .run(context -> assertThat(
                                context.getBean(DataTransformService.class).settings())
                        .isEqualTo(new Settings(
                                2L * 1024 * 1024,
                                3L * 1024 * 1024,
                                64 * 1024,
                                2000,
                                77,
                                4000,
                                Set.of(ExpressionSource.VARIABLE, ExpressionSource.DEPLOYMENT))));
    }

    @Test
    void disabledConfiguresNothing() {
        runner.withPropertyValues("operaton.extensions.connector.data-transform.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(DataTransformConnectorPlugin.class));
    }

    @Test
    void invalidLimitStopsTheStartupNamingTheLimit() {
        runner.withPropertyValues("operaton.extensions.connector.data-transform.max-recursion-depth=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("maxRecursionDepth must be between 1 and 1000, got 0"));
        runner.withPropertyValues("operaton.extensions.connector.data-transform.max-evaluation-time=0s")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("maxEvaluationMillis must be between 1"));
    }

    @Test
    void anUnknownExpressionSourceStopsTheStartup() {
        runner.withPropertyValues("operaton.extensions.connector.data-transform.expression-sources=file")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void anEmptyExpressionSourceListStopsTheStartup() {
        runner.withPropertyValues("operaton.extensions.connector.data-transform.expression-sources=")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("expressionSources must name at least one"));
    }

    @Test
    void aDelegateBeanOfTheApplicationIsKept() {
        runner.withBean("dataTransform", String.class, () -> "mine")
                .run(context -> assertThat(context.getBean("dataTransform")).isEqualTo("mine"));
    }
}
