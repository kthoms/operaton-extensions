/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import javax.sql.DataSource;
import org.camunda.bpm.engine.batch.Batch;
import org.camunda.bpm.engine.impl.interceptor.CommandContext;
import org.camunda.community.batch.CustomBatchJobHandler;
import org.camunda.community.batch.spring.CustomBatchBuilderSupplier;
import org.camunda.community.batch.spring.FailsafeCustomBatchJobHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.interceptor.TransactionProxyFactoryBean;

/**
 * The released camunda-platform-7-custom-batch-spring 1.20.1 on Operaton, through the bridge, on Spring 7 (Spring Boot
 * 4.2): {@code FailsafeCustomBatchJobHandler} cannot run, and this test asserts the exact failure, as the evidence behind
 * the artifact's {@code except} line (it does not count as verification).
 *
 * <p>The handler runs each item through a {@code TransactionProxyFactoryBean} whose target is a lambda
 * ({@code BiConsumer}) and which sets {@code proxyTargetClass}; Spring 7 then builds a proxy that is not a
 * {@code BiConsumer}, and the cast the extension makes fails with a {@code ClassCastException}. The failure is Spring's,
 * not the bridge's: {@link #springBuildsNoBiConsumerProxyForALambdaTarget} reproduces it without the bridge or an
 * engine. The {@link CustomBatchBuilderSupplier} of the same artifact works and is exercised alongside.
 */
class BatchSpringExpectedFailureTest {

    private ProcessEngine engine;

    @AfterEach
    void closeEngine() {
        if (engine != null) {
            engine.close();
        }
    }

    /** The extension's own proxy construction, without the bridge and without an engine. */
    @Test
    void springBuildsNoBiConsumerProxyForALambdaTarget() throws Exception {
        DataSource dataSource = new DriverManagerDataSource("jdbc:h2:mem:proxy-" + UUID.randomUUID(), "sa", "");
        Properties attributes = new Properties();
        attributes.put("*", "PROPAGATION_REQUIRES_NEW");
        TransactionProxyFactoryBean proxyFactory = new TransactionProxyFactoryBean();
        proxyFactory.setTransactionManager(new DataSourceTransactionManager(dataSource));
        BiConsumer<String, String> target = (a, b) -> {};
        proxyFactory.setTarget(target);
        proxyFactory.setTransactionAttributes(attributes);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.afterPropertiesSet();

        assertThat(proxyFactory.getObject()).isNotInstanceOf(BiConsumer.class);
    }

    static final class SpringHandler extends FailsafeCustomBatchJobHandler<Integer> {
        final Queue<RuntimeException> failures = new ConcurrentLinkedQueue<>();
        final Queue<Integer> handled = new ConcurrentLinkedQueue<>();

        SpringHandler(DataSource dataSource) {
            super(new DataSourceTransactionManager(dataSource));
        }

        @Override
        public String getType() {
            return "verification-failsafe-batch";
        }

        @Override
        public void executeFailsafe(Integer item, CommandContext commandContext) {
            handled.add(item);
        }

        @Override
        public void handleRuntimeException(RuntimeException exception) {
            failures.add(exception);
        }
    }

    @Test
    void failsafeHandlerFailsOnSpring7WithAClassCastException() {
        String jdbcUrl = "jdbc:h2:mem:failsafe-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000";
        SpringHandler handler = new SpringHandler(new DriverManagerDataSource(jdbcUrl, "sa", ""));
        engine = BatchEngines.start("batch-spring", jdbcUrl, false, null, handler);

        // the supplier of the same artifact builds the batch on the engine
        Batch batch = new CustomBatchBuilderSupplier<Integer>(
                        BatchEngines.foreign(engine).getProcessEngineConfiguration())
                .get()
                .batchData(List.of(1, 2))
                .jobHandler(handler)
                .jobsPerSeed(1)
                .invocationsPerBatchJob(2)
                .create();
        assertThat(batch.getTotalJobs()).isEqualTo(1);
        assertThat(batch.getType()).isEqualTo("verification-failsafe-batch");
        ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .getJobExecutor()
                .start();

        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> {
                    assertThat(engine.getManagementService().createJobQuery().count())
                            .isZero();
                    assertThat(engine.getManagementService().createBatchQuery().count())
                            .isZero();
                });

        // each of the two items failed in the extension's proxy, and no item was handled
        assertThat(handler.failures).hasSize(2);
        assertThat(handler.failures)
                .allSatisfy(failure -> assertThat(failure)
                        .isInstanceOf(ClassCastException.class)
                        .hasMessageContaining("cannot be cast to class java.util.function.BiConsumer"));
        assertThat(handler.handled).isEmpty();
    }

    /** The core artifact's handler runs the same batch, so the failure above is the Spring artifact's alone. */
    @Test
    void theCoreHandlerRunsTheSameBatchThroughTheSameSupplier() {
        Queue<Integer> handled = new ConcurrentLinkedQueue<>();
        CustomBatchJobHandler<Integer> handler = new CustomBatchJobHandler<>() {
            @Override
            public String getType() {
                return "verification-core-batch";
            }

            @Override
            public void execute(List<Integer> items, CommandContext commandContext) {
                handled.addAll(items);
            }
        };
        engine = BatchEngines.start("batch-spring-core", null, false, null, handler);

        new CustomBatchBuilderSupplier<Integer>(BatchEngines.foreign(engine).getProcessEngineConfiguration())
                .get()
                .batchData(List.of(1, 2))
                .jobHandler(handler)
                .jobsPerSeed(1)
                .invocationsPerBatchJob(2)
                .create();
        ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                .getJobExecutor()
                .start();

        await().atMost(Duration.ofSeconds(60))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> {
                    assertThat(engine.getManagementService().createBatchQuery().count())
                            .isZero();
                    assertThat(handled).containsExactlyInAnyOrder(1, 2);
                });
    }
}
