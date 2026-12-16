/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.historyarchives3.internal.Settings;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.container.impl.metadata.PropertyHelper;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;

class HistoryArchiveS3PluginConfigurationTest {

    private static HistoryArchiveS3Plugin valid() {
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
        plugin.setBucket("b");
        return plugin;
    }

    @Test
    void defaultsAreSafe() {
        Settings settings = valid().validate();

        assertThat(settings.bucket()).isEqualTo("b");
        assertThat(settings.prefix()).isEqualTo("history/");
        assertThat(settings.compression()).isEqualTo(Compression.GZIP);
        assertThat(settings.parts()).containsExactlyInAnyOrder(ArchivePart.values());
        assertThat(settings.overwrite()).isFalse();
        assertThat(settings.verifyBucketOnStart()).isTrue();
        assertThat(settings.instancesPerJob()).isEqualTo(25);
        assertThat(settings.sweepInterval()).as("no schedule unless asked for").isNull();
        assertThat(settings.sweepMinAge()).isEqualTo(Duration.ofMinutes(5));
        assertThat(settings.sweepStartFrom()).isEqualTo(Instant.EPOCH);
        assertThat(settings.sweepMaxInstances()).isEqualTo(10_000);
        assertThat(settings.incidentMessageLimit())
                .as("the incident message column on Oracle")
                .isEqualTo(2000);
        assertThat(settings.accessKey()).isNull();
    }

    @Test
    void normalizesThePrefix() {
        HistoryArchiveS3Plugin plugin = valid();
        plugin.setPrefix("archive/operaton");
        assertThat(plugin.validate().prefix()).isEqualTo("archive/operaton/");

        plugin.setPrefix("");
        assertThat(plugin.validate().prefix()).isEmpty();
    }

    @Test
    void readsEveryOption() {
        HistoryArchiveS3Plugin plugin = valid();
        plugin.setEndpoint("http://minio:9000");
        plugin.setAllowInsecureHttp(true);
        plugin.setRegion("eu-west-1");
        plugin.setAccessKey("ak");
        plugin.setSecretKey("sk");
        plugin.setSessionToken("st");
        plugin.setPathStyleAccess(true);
        plugin.setConnectTimeout("PT2S");
        plugin.setSocketTimeout("PT30S");
        plugin.setCompression("none");
        plugin.setParts("TASKS, variables");
        plugin.setOverwrite(true);
        plugin.setVerifyBucketOnStart(false);
        plugin.setInstancesPerJob(7);
        plugin.setJobsPerSeed(3);
        plugin.setSweepInterval("PT15M");
        plugin.setSweepMinAge("PT0S");
        plugin.setSweepStartFrom("2026-01-01T00:00:00Z");
        plugin.setSweepMaxInstances(50);
        plugin.setSweepProcessDefinitionKeys("order");
        plugin.setSweepTenantIds("t1");
        plugin.setBatchHistoryTimeToLive("P30D");

        Settings settings = plugin.validate();

        assertThat(settings.endpoint()).isEqualTo("http://minio:9000");
        assertThat(settings.region()).isEqualTo("eu-west-1");
        assertThat(settings.accessKey()).isEqualTo("ak");
        assertThat(settings.secretKey()).isEqualTo("sk");
        assertThat(settings.sessionToken()).isEqualTo("st");
        assertThat(settings.pathStyleAccess()).isTrue();
        assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(settings.socketTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.compression()).isEqualTo(Compression.NONE);
        assertThat(settings.parts()).containsExactlyInAnyOrder(ArchivePart.TASKS, ArchivePart.VARIABLES);
        assertThat(settings.overwrite()).isTrue();
        assertThat(settings.verifyBucketOnStart()).isFalse();
        assertThat(settings.instancesPerJob()).isEqualTo(7);
        assertThat(settings.jobsPerSeed()).isEqualTo(3);
        assertThat(settings.sweepInterval()).isEqualTo(Duration.ofMinutes(15));
        assertThat(settings.sweepMinAge()).isZero();
        assertThat(settings.sweepStartFrom()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(settings.sweepMaxInstances()).isEqualTo(50);
        assertThat(settings.sweepProcessDefinitionKeys()).containsExactly("order");
        assertThat(settings.sweepTenantIds()).containsExactly("t1");
        assertThat(settings.batchHistoryTimeToLive()).isEqualTo("P30D");
    }

    @Test
    void bpmPlatformXmlPropertiesSetEveryDocumentedProperty() {
        // what the container does with the <properties> of a <plugin> in bpm-platform.xml
        Map<String, String> xml = new LinkedHashMap<>();
        xml.put("bucket", "archive");
        xml.put("prefix", "ops/history");
        xml.put("endpoint", "http://minio:9000");
        xml.put("allowInsecureHttp", "true");
        xml.put("region", "eu-west-1");
        xml.put("accessKey", "ak");
        xml.put("secretKey", "sk");
        xml.put("sessionToken", "st");
        xml.put("pathStyleAccess", "false");
        xml.put("connectTimeout", "PT2S");
        xml.put("socketTimeout", "PT30S");
        xml.put("compression", "NONE");
        xml.put("parts", "TASKS,VARIABLES");
        xml.put("overwrite", "true");
        xml.put("verifyBucketOnStart", "false");
        xml.put("instancesPerJob", "7");
        xml.put("jobsPerSeed", "3");
        xml.put("sweepInterval", "PT15M");
        xml.put("sweepMinAge", "PT1M");
        xml.put("sweepStartFrom", "2026-01-01T00:00:00Z");
        xml.put("sweepMaxInstances", "50");
        xml.put("sweepProcessDefinitionKeys", "order,invoice");
        xml.put("sweepTenantIds", "t1,t2");
        xml.put("batchHistoryTimeToLive", "30");
        xml.put("incidentMessageLimit", "4000");
        xml.put("maxArchiveSize", "1048576");
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();

        PropertyHelper.applyProperties(plugin, xml);
        Settings settings = plugin.validate();

        assertThat(settings.bucket()).isEqualTo("archive");
        assertThat(settings.prefix()).isEqualTo("ops/history/");
        assertThat(settings.endpoint()).isEqualTo("http://minio:9000");
        assertThat(settings.region()).isEqualTo("eu-west-1");
        assertThat(settings.accessKey()).isEqualTo("ak");
        assertThat(settings.secretKey()).isEqualTo("sk");
        assertThat(settings.sessionToken()).isEqualTo("st");
        assertThat(settings.pathStyleAccess()).isFalse();
        assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(settings.socketTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.compression()).isEqualTo(Compression.NONE);
        assertThat(settings.parts()).containsExactlyInAnyOrder(ArchivePart.TASKS, ArchivePart.VARIABLES);
        assertThat(settings.overwrite()).isTrue();
        assertThat(settings.verifyBucketOnStart()).isFalse();
        assertThat(settings.instancesPerJob()).isEqualTo(7);
        assertThat(settings.jobsPerSeed()).isEqualTo(3);
        assertThat(settings.sweepInterval()).isEqualTo(Duration.ofMinutes(15));
        assertThat(settings.sweepMinAge()).isEqualTo(Duration.ofMinutes(1));
        assertThat(settings.sweepStartFrom()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
        assertThat(settings.sweepMaxInstances()).isEqualTo(50);
        assertThat(settings.sweepProcessDefinitionKeys()).containsExactlyInAnyOrder("order", "invoice");
        assertThat(settings.sweepTenantIds()).containsExactlyInAnyOrder("t1", "t2");
        assertThat(settings.batchHistoryTimeToLive()).isEqualTo("30");
        assertThat(settings.incidentMessageLimit()).isEqualTo(4000);
        assertThat(settings.maxArchiveSize()).isEqualTo(1_048_576L);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void anIncidentMessageLimitOutsideOneTo4000IsRefused(int limit) {
        assertThatThrownBy(
                        () -> configured(p -> p.setIncidentMessageLimit(limit)).validate())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("incident-message-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theIncidentMessageLimitBoundsAreAccepted(int limit) {
        assertThat(configured(p -> p.setIncidentMessageLimit(limit)).validate().incidentMessageLimit())
                .isEqualTo(limit);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 2_147_483_639L, Long.MAX_VALUE})
    void aMaxArchiveSizeOutsideItsBoundsIsRefused(long size) {
        assertThatThrownBy(() -> configured(p -> p.setMaxArchiveSize(size)).validate())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("max-archive-size must be a number of bytes between 1 and 2147483638")
                .hasMessageContaining("was " + size);
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2_147_483_638L})
    void theMaxArchiveSizeBoundsAreAccepted(long size) {
        assertThat(configured(p -> p.setMaxArchiveSize(size)).validate().maxArchiveSize())
                .isEqualTo(size);
    }

    @Test
    void theMaxArchiveSizeDefaultsTo64MiB() {
        assertThat(valid().validate().maxArchiveSize()).isEqualTo(67_108_864L);
    }

    @Test
    void anOutOfRangeMaxArchiveSizeStopsTheEngineStart() {
        HistoryArchiveS3Plugin plugin = TestEngine.offlinePlugin();
        plugin.setMaxArchiveSize(0);

        assertThatThrownBy(() -> TestEngine.start(plugin))
                .hasStackTraceContaining("max-archive-size must be a number of bytes between 1 and 2147483638");
    }

    @Test
    void everySetterCanBeReachedFromBpmPlatformXml() {
        // the class guard for the property above: the container converts a value only to these types, and it
        // refuses a setter name that has two overloads
        Set<Class<?>> convertible = Set.of(String.class, int.class, long.class, float.class, boolean.class);
        List<Method> setters = Arrays.stream(HistoryArchiveS3Plugin.class.getMethods())
                .filter(method -> method.getName().startsWith("set") && method.getParameterCount() == 1)
                .toList();

        assertThat(setters).hasSizeGreaterThanOrEqualTo(23);
        assertThat(setters)
                .allSatisfy(
                        setter -> assertThat(convertible).as(setter.getName()).contains(setter.getParameterTypes()[0]));
        assertThat(setters.stream().map(Method::getName)).doesNotHaveDuplicates();
    }

    @Test
    void theBatchHistoryTimeToLiveTakesTheEnginesFormat() {
        assertThat(configured(p -> p.setBatchHistoryTimeToLive("P5D"))
                        .validate()
                        .batchHistoryTimeToLive())
                .isEqualTo("P5D");
        assertThat(configured(p -> p.setBatchHistoryTimeToLive("30")).validate().batchHistoryTimeToLive())
                .isEqualTo("30");
        assertThat(configured(p -> p.setBatchHistoryTimeToLive(" ")).validate().batchHistoryTimeToLive())
                .isNull();
    }

    @Test
    void theSettingsNeverShowTheCredentials() {
        HistoryArchiveS3Plugin plugin = valid();
        plugin.setAccessKey("AKIA-SECRET-ID");
        plugin.setSecretKey("very-secret");
        plugin.setSessionToken("token-value");

        assertThat(plugin.validate().toString())
                .doesNotContain("AKIA-SECRET-ID", "very-secret", "token-value")
                .contains("static");
    }

    @Test
    void refusesInvalidConfigurationNamingTheProperty() {
        assertInvalid(new HistoryArchiveS3Plugin(), "bucket is required");
        assertInvalid(configured(p -> p.setBucket(" ")), "bucket is required");
        assertInvalid(configured(p -> p.setEndpoint("minio:9000")), "endpoint is not a valid URL");
        assertInvalid(configured(p -> p.setAccessKey("ak")), "access-key and secret-key must be set together");
        assertInvalid(configured(p -> p.setSecretKey("sk")), "access-key and secret-key must be set together");
        assertInvalid(configured(p -> p.setSessionToken("st")), "session-token requires access-key");
        assertInvalid(configured(p -> p.setCompression(null)), "compression must be one of [NONE, GZIP]");
        assertInvalid(configured(p -> p.setCompression("zip")), "compression must be one of [NONE, GZIP]");
        assertInvalid(configured(p -> p.setParts(null)), "parts must name at least one of");
        assertInvalid(configured(p -> p.setParts(" ")), "parts must name at least one of");
        assertInvalid(configured(p -> p.setParts("TASKS,,VARIABLES")), "parts has an empty element");
        assertInvalid(configured(p -> p.setParts("TASKS,ATTACHMENTS")), "unknown part 'ATTACHMENTS'");
        assertInvalid(configured(p -> p.setSweepTenantIds("t1,")), "sweep-tenant-ids has an empty element");
        assertInvalid(configured(p -> p.setInstancesPerJob(0)), "instances-per-job must be at least 1");
        assertInvalid(configured(p -> p.setJobsPerSeed(-1)), "jobs-per-seed must not be negative");
        assertInvalid(configured(p -> p.setSweepMaxInstances(0)), "sweep-max-instances must be at least 1");
        assertInvalid(configured(p -> p.setSweepInterval("15 minutes")), "sweep-interval must be an ISO 8601 duration");
        assertInvalid(configured(p -> p.setSweepInterval("PT0S")), "sweep-interval must be a positive duration");
        assertInvalid(configured(p -> p.setSweepMinAge("-PT1M")), "sweep-min-age must not be negative");
        assertInvalid(configured(p -> p.setConnectTimeout("PT0S")), "connect-timeout must be a positive duration");
        assertInvalid(
                configured(p -> p.setSweepStartFrom("yesterday")), "sweep-start-from must be an ISO 8601 instant");
        assertInvalid(configured(p -> p.setBatchHistoryTimeToLive("soon")), "batch-history-time-to-live");
        assertInvalid(
                configured(p -> p.setBatchHistoryTimeToLive("PT12H")),
                "batch-history-time-to-live must be a number of days");
        assertInvalid(configured(p -> p.setBatchHistoryTimeToLive("P1DT1H")), "batch-history-time-to-live");
        assertInvalid(configured(p -> p.setBatchHistoryTimeToLive("-1")), "batch-history-time-to-live");
        assertInvalid(configured(p -> p.setPrefix("/abs")), "prefix must not start with '/'");
    }

    @Test
    void registersTheBatchTypeTheSweepJobAndTheBatchHistoryTimeToLive() {
        HistoryArchiveS3Plugin plugin = valid();
        plugin.setRegion("eu-west-1");
        plugin.setBatchHistoryTimeToLive("P30D");
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();

        plugin.preInit(configuration);

        assertThat(configuration.getCustomBatchJobHandlers())
                .singleElement()
                .extracting(handler -> handler.getType())
                .isEqualTo("history-archive-s3");
        assertThat(configuration.getCustomJobHandlers())
                .singleElement()
                .extracting(handler -> handler.getType())
                .isEqualTo("history-archive-s3-sweep");
        assertThat(configuration.getBatchOperationsForHistoryCleanup()).containsEntry("history-archive-s3", "P30D");
        plugin.close();
    }

    @Test
    void theEngineStillHasTheShutdownCommandThePluginWaitsFor() throws Exception {
        assertThat(Class.forName(
                        io.github.kthoms.operaton.plugin.historyarchives3.internal.CloseOnEngineShutdownInterceptor
                                .ENGINE_CLOSE_COMMAND))
                .isAssignableTo(org.operaton.bpm.engine.impl.interceptor.Command.class);
    }

    @Test
    void oneInstanceServesOneEngine() {
        HistoryArchiveS3Plugin plugin = valid();
        plugin.setRegion("eu-west-1");
        plugin.preInit(new StandaloneInMemProcessEngineConfiguration());

        assertThatThrownBy(() -> plugin.preInit(new StandaloneInMemProcessEngineConfiguration()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("serves one engine");
        plugin.close();
    }

    @Test
    void anInvalidConfigurationStopsTheEngineStart() {
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();

        assertThatThrownBy(() -> TestEngine.start(plugin))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bucket is required");
    }

    @Test
    void refusesToStartWithoutHistory() {
        HistoryArchiveS3Plugin plugin = TestEngine.offlinePlugin();

        assertThatThrownBy(() -> TestEngine.start(plugin, configuration -> configuration.setHistory("none")))
                .hasStackTraceContaining("history level is 'none'");
    }

    @Test
    void theArchiveIsOnlyAvailableOnceTheEngineIsBuilt() {
        HistoryArchiveS3Plugin plugin = valid();

        assertThatThrownBy(plugin::getArchive)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not built yet");
        assertThatThrownBy(plugin::getSettings).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anArchiveRequestNamesIdsOrCriteriaNotBoth() {
        assertThatThrownBy(() -> ArchiveRequest.builder()
                        .processInstanceIds(Set.of("a"))
                        .finishedBefore(Instant.now())
                        .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("either process instance ids or query criteria");
        assertThatThrownBy(() -> ArchiveRequest.builder().processInstanceIds(List.of(" ")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ArchiveRequest.builder().limit(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static HistoryArchiveS3Plugin configured(java.util.function.Consumer<HistoryArchiveS3Plugin> change) {
        HistoryArchiveS3Plugin plugin = valid();
        change.accept(plugin);
        return plugin;
    }

    private static void assertInvalid(HistoryArchiveS3Plugin plugin, String message) {
        assertThatThrownBy(plugin::validate)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(message);
    }
}
