/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.historyarchives3.ArchivePart;
import io.github.kthoms.operaton.plugin.historyarchives3.Compression;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchive;
import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveS3Plugin;
import io.github.kthoms.operaton.plugin.historyarchives3.internal.Settings;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class HistoryArchiveS3AutoConfigurationTest {

    private static final String P = "operaton.extensions.plugin.history-archive-s3.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(HistoryArchiveS3AutoConfiguration.class));

    @Test
    void registersThePluginWithTheDefaultsOfThePlugin() {
        runner.withPropertyValues(P + "bucket=archive").run(context -> {
            assertThat(context).hasSingleBean(HistoryArchiveS3Plugin.class);
            Settings settings = context.getBean(HistoryArchiveS3Plugin.class).validate();
            Settings plugin = defaults();
            assertThat(settings).usingRecursiveComparison().isEqualTo(plugin);
        });
    }

    /** The settings of a plugin that was configured by hand with the bucket only: the defaults to mirror. */
    private static Settings defaults() {
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
        plugin.setBucket("archive");
        return plugin.validate();
    }

    @Test
    void mapsEveryProperty() {
        runner.withPropertyValues(
                        P + "bucket=archive",
                        P + "prefix=ops/history",
                        P + "endpoint=http://minio:9000",
                        P + "allow-insecure-http=true",
                        P + "region=eu-central-1",
                        P + "access-key=ak",
                        P + "secret-key=sk",
                        P + "session-token=st",
                        P + "path-style-access=true",
                        P + "connect-timeout=2s",
                        P + "socket-timeout=45s",
                        P + "compression=none",
                        P + "parts=tasks,variables",
                        P + "overwrite=true",
                        P + "verify-bucket-on-start=false",
                        P + "instances-per-job=7",
                        P + "jobs-per-seed=3",
                        P + "sweep-interval=15m",
                        P + "sweep-min-age=1m",
                        P + "sweep-start-from=2026-01-01T00:00:00Z",
                        P + "sweep-max-instances=500",
                        P + "sweep-process-definition-keys=order,invoice",
                        P + "sweep-tenant-ids=t1",
                        P + "batch-history-time-to-live=P30D")
                .run(context -> {
                    Settings settings =
                            context.getBean(HistoryArchiveS3Plugin.class).validate();
                    assertThat(settings.bucket()).isEqualTo("archive");
                    assertThat(settings.prefix()).isEqualTo("ops/history/");
                    assertThat(settings.endpoint()).isEqualTo("http://minio:9000");
                    assertThat(settings.region()).isEqualTo("eu-central-1");
                    assertThat(settings.accessKey()).isEqualTo("ak");
                    assertThat(settings.secretKey()).isEqualTo("sk");
                    assertThat(settings.sessionToken()).isEqualTo("st");
                    assertThat(settings.pathStyleAccess()).isTrue();
                    assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(settings.socketTimeout()).isEqualTo(Duration.ofSeconds(45));
                    assertThat(settings.compression()).isEqualTo(Compression.NONE);
                    assertThat(settings.parts()).containsExactlyInAnyOrder(ArchivePart.TASKS, ArchivePart.VARIABLES);
                    assertThat(settings.overwrite()).isTrue();
                    assertThat(settings.verifyBucketOnStart()).isFalse();
                    assertThat(settings.instancesPerJob()).isEqualTo(7);
                    assertThat(settings.jobsPerSeed()).isEqualTo(3);
                    assertThat(settings.sweepInterval()).isEqualTo(Duration.ofMinutes(15));
                    assertThat(settings.sweepMinAge()).isEqualTo(Duration.ofMinutes(1));
                    assertThat(settings.sweepStartFrom()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
                    assertThat(settings.sweepMaxInstances()).isEqualTo(500);
                    assertThat(settings.sweepProcessDefinitionKeys()).containsExactlyInAnyOrder("order", "invoice");
                    assertThat(settings.sweepTenantIds()).containsExactly("t1");
                    assertThat(settings.batchHistoryTimeToLive()).isEqualTo("P30D");
                });
    }

    @Test
    void invalidConfigurationFailsTheContext() {
        runner.run(
                context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("bucket is required"));
        runner.withPropertyValues(P + "bucket=b", P + "instances-per-job=0")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("instances-per-job must be at least 1"));
    }

    @Test
    void emptyPartsAndUnparseableListsFailTheContext() {
        runner.withPropertyValues(P + "bucket=b", P + "parts=")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("parts must name at least one"));
        runner.withPropertyValues(P + "bucket=b", P + "sweep-tenant-ids[0]=a,b")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("sweep-tenant-ids has the element 'a,b', which contains a comma"));
        runner.withPropertyValues(P + "bucket=b", P + "batch-history-time-to-live=PT12H")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("batch-history-time-to-live must be a number of days"));
    }

    @Test
    void theIncidentMessageLimitDefaultsTo2000AndCanBeRaisedTo4000() {
        runner.withPropertyValues(P + "bucket=b")
                .run(context -> assertThat(context.getBean(HistoryArchiveS3Plugin.class)
                                .validate()
                                .incidentMessageLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(P + "bucket=b", P + "incident-message-limit=4000")
                .run(context -> assertThat(context.getBean(HistoryArchiveS3Plugin.class)
                                .validate()
                                .incidentMessageLimit())
                        .isEqualTo(4000));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void anIncidentMessageLimitOutsideOneTo4000FailsTheContext(int limit) {
        runner.withPropertyValues(P + "bucket=b", P + "incident-message-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("incident-message-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void theMaxArchiveSizeDefaultsTo64MiBAndTakesBytesOrASize() {
        runner.withPropertyValues(P + "bucket=b")
                .run(context -> assertThat(context.getBean(HistoryArchiveS3Plugin.class)
                                .validate()
                                .maxArchiveSize())
                        .isEqualTo(67_108_864L));
        runner.withPropertyValues(P + "bucket=b", P + "max-archive-size=1024")
                .run(context -> assertThat(context.getBean(HistoryArchiveS3Plugin.class)
                                .validate()
                                .maxArchiveSize())
                        .isEqualTo(1024L));
        runner.withPropertyValues(P + "bucket=b", P + "max-archive-size=8MB")
                .run(context -> assertThat(context.getBean(HistoryArchiveS3Plugin.class)
                                .validate()
                                .maxArchiveSize())
                        .isEqualTo(8L * 1024 * 1024));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "2147483639"})
    void aMaxArchiveSizeOutsideItsBoundsFailsTheContext(String size) {
        runner.withPropertyValues(P + "bucket=b", P + "max-archive-size=" + size)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "max-archive-size must be a number of bytes between 1 and 2147483638"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context)
                        .doesNotHaveBean(HistoryArchiveS3Plugin.class)
                        .doesNotHaveBean(HistoryArchive.class));
    }

    @Test
    void backsOffForAnApplicationDefinedPlugin() {
        runner.withBean("mine", HistoryArchiveS3Plugin.class, HistoryArchiveS3Plugin::new)
                .run(context -> assertThat(context)
                        .hasSingleBean(HistoryArchiveS3Plugin.class)
                        .hasBean("mine"));
    }

    @Test
    void thereIsNoArchiveBeanWithoutAnEngine() {
        runner.withPropertyValues(P + "bucket=archive")
                .run(context -> assertThat(context).doesNotHaveBean(HistoryArchive.class));
    }
}
