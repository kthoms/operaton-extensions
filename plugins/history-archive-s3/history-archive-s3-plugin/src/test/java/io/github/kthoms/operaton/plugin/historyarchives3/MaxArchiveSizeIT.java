/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.batch.Batch;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.variable.Variables;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/** {@code max-archive-size} against LocalStack and a real embedded engine: write refused, read bounded, the boundary exact. */
class MaxArchiveSizeIT {

    private static final long SMALL = 1024;
    /** Above the compressed size of the fixture document, below its size with a 20 kB filler. */
    private static final long MEDIUM = 4096;

    private final List<TestEngine> engines = new ArrayList<>();
    private String bucket;

    @BeforeAll
    static void startS3() {
        LocalStackSupport.ensureStarted();
    }

    @AfterEach
    void tearDown() {
        ClockUtil.reset();
        engines.forEach(TestEngine::close);
    }

    private TestEngine start(java.util.function.Consumer<HistoryArchiveS3Plugin> configure) {
        return start(configure, c -> {});
    }

    private TestEngine start(
            java.util.function.Consumer<HistoryArchiveS3Plugin> configure,
            java.util.function.Consumer<org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration>
                    custom) {
        if (bucket == null) {
            bucket = LocalStackSupport.newBucket();
        }
        HistoryArchiveS3Plugin plugin = LocalStackSupport.plugin(bucket);
        plugin.setCompression("NONE");
        plugin.setOverwrite(true);
        configure.accept(plugin);
        TestEngine engine = TestEngine.start(plugin, custom);
        engines.add(engine);
        return engine;
    }

    private static String jdbcUrlOf(TestEngine engine) {
        return ((ProcessEngineConfigurationImpl) engine.engine.getProcessEngineConfiguration()).getJdbcUrl();
    }

    private void put(String key, byte[] bytes, Map<String, String> metadata) {
        try (S3Client admin = LocalStackSupport.admin()) {
            admin.putObject(
                    PutObjectRequest.builder()
                            .bucket(bucket)
                            .key(key)
                            .metadata(metadata)
                            .build(),
                    RequestBody.fromBytes(bytes));
        }
    }

    private boolean exists(String key) {
        try (S3Client admin = LocalStackSupport.admin()) {
            admin.headObject(b -> b.bucket(bucket).key(key));
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        }
    }

    // ---- write -------------------------------------------------------------------------------

    @Test
    void anArchiveOfExactlyTheLimitIsWrittenAndReadableAndOneByteMoreIsRefusedWithTheHistoryKept() {
        ClockUtil.setCurrentTime(new Date(1_700_000_000_000L)); // the document embeds its time: same size twice
        TestEngine first = start(plugin -> {});
        String id = first.finishedInstance(Variables.createVariables());
        long size = first.plugin.getArchive().archiveNow(id).sizeBytes();

        // a second engine on the same database, with the limit set to the size of the document
        TestEngine exact = start(plugin -> plugin.setMaxArchiveSize(size), c -> c.setJdbcUrl(jdbcUrlOf(first)));
        ArchiveResult written = exact.plugin.getArchive().archiveNow(id);
        assertThat(written.written()).isTrue();
        assertThat(written.sizeBytes()).isEqualTo(size);
        assertThat(exact.plugin.getArchive().read(id).get("processInstance")).isNotNull();

        TestEngine refusing = start(
                plugin -> {
                    plugin.setMaxArchiveSize(size - 1);
                    plugin.setPrefix("refused/");
                },
                c -> c.setJdbcUrl(jdbcUrlOf(first)));
        HistoryArchive archive = refusing.plugin.getArchive();
        Batch batch = archive.archive(
                        ArchiveRequest.builder().processInstanceIds(List.of(id)).build())
                .orElseThrow();

        ManagementService management = refusing.engine.getManagementService();
        for (Job seed : refusing.jobs(batch.getSeedJobDefinitionId())) {
            management.executeJob(seed.getId());
        }
        Job job = refusing.jobs(batch.getBatchJobDefinitionId()).get(0);
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThatThrownBy(() -> management.executeJob(job.getId()))
                    .isInstanceOf(HistoryArchiveException.class)
                    .hasStackTraceContaining(id)
                    .hasStackTraceContaining("archive document")
                    .hasStackTraceContaining("limit of " + (size - 1) + " bytes (max-archive-size)");
        }

        assertThat(exists(archive.key(id))).as("nothing was written").isFalse();
        assertThat(refusing.engine
                        .getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(id)
                        .count())
                .as("the history stays in the database")
                .isEqualTo(1);
        assertThat(refusing.engine
                        .getRuntimeService()
                        .createIncidentQuery()
                        .configuration(job.getId())
                        .count())
                .as("the failed job ends as an incident")
                .isEqualTo(1);
        assertThatThrownBy(() -> archive.archiveNow(id))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("max-archive-size");
    }

    @Test
    void aDocumentOverTheLimitIsRefusedEvenWhenItsCompressedBytesFit() {
        ClockUtil.setCurrentTime(new Date(1_700_000_000_000L));
        TestEngine first = start(plugin -> plugin.setCompression("GZIP"));
        String id = first.finishedInstance(Variables.createVariables()
                .putValueTyped("filler", Variables.byteArrayValue(new byte[20_000]))); // compresses to a few bytes
        long gzipped = first.plugin.getArchive().archiveNow(id).sizeBytes();
        assertThat(gzipped).as("the stored (compressed) bytes fit the limit").isLessThan(MEDIUM);

        TestEngine small = start(
                plugin -> {
                    plugin.setCompression("GZIP");
                    plugin.setMaxArchiveSize(MEDIUM);
                    plugin.setPrefix("small/");
                },
                c -> c.setJdbcUrl(jdbcUrlOf(first)));

        assertThatThrownBy(() -> small.plugin.getArchive().archiveNow(id))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("The archive document of process instance " + id)
                .hasMessageContaining("grew past the limit of " + MEDIUM + " bytes (max-archive-size)")
                .hasMessageNotContaining("stored archive");
        assertThat(exists(small.plugin.getArchive().key(id))).isFalse();
    }

    @Test
    void aGzipDocumentOfExactlyTheLimitIsWrittenAndReadBack() {
        ClockUtil.setCurrentTime(new Date(1_700_000_000_000L));
        TestEngine plain = start(plugin -> {});
        String id = plain.finishedInstance(Variables.createVariables());
        long documentBytes = plain.plugin.getArchive().archiveNow(id).sizeBytes(); // uncompressed: the document

        TestEngine gzip = start(
                plugin -> {
                    plugin.setCompression("GZIP");
                    plugin.setMaxArchiveSize(documentBytes);
                    plugin.setPrefix("gz/");
                },
                c -> c.setJdbcUrl(jdbcUrlOf(plain)));
        ArchiveResult written = gzip.plugin.getArchive().archiveNow(id);

        assertThat(written.written()).isTrue();
        assertThat(written.key()).endsWith(".json.gz");
        assertThat(gzip.plugin.getArchive().readJson(id)).hasSize((int) documentBytes);
    }

    @Test
    void aDocumentMuchLargerThanTheLimitIsRefusedWhileItIsBuilt() {
        TestEngine engine = start(plugin -> plugin.setMaxArchiveSize(SMALL));
        String id = engine.finishedInstance(
                Variables.createVariables().putValueTyped("huge", Variables.byteArrayValue(new byte[4 * 1024 * 1024])));

        assertThatThrownBy(() -> engine.plugin.getArchive().archiveNow(id))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("grew past the limit of " + SMALL + " bytes (max-archive-size)")
                .hasMessageContaining(id);
        assertThat(exists(engine.plugin.getArchive().key(id))).isFalse();
    }

    // ---- read --------------------------------------------------------------------------------

    @Test
    void anObjectOfExactlyTheLimitIsReadAndOneByteMoreFails() {
        TestEngine engine = start(plugin -> plugin.setMaxArchiveSize(SMALL));
        HistoryArchive archive = engine.plugin.getArchive();
        byte[] exact = json(SMALL);
        byte[] over = json(SMALL + 1);
        put(archive.key("exact"), exact, Map.of("sha256", Sha.of(exact)));
        put(archive.key("over"), over, Map.of("sha256", Sha.of(over)));

        assertThat(archive.readJson("exact")).hasSize((int) SMALL);
        assertThatThrownBy(() -> archive.readJson("over"))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining(archive.key("over"))
                .hasMessageContaining("" + (SMALL + 1))
                .hasMessageContaining("over the limit of " + SMALL + " bytes (max-archive-size)");
    }

    @Test
    void aGzipObjectThatDecompressesToOverTheLimitFailsTheRead() throws IOException {
        TestEngine engine = start(plugin -> {
            plugin.setCompression("GZIP");
            plugin.setMaxArchiveSize(SMALL);
        });
        HistoryArchive archive = engine.plugin.getArchive();
        byte[] exact = gzip(json(SMALL));
        byte[] over = gzip(json(SMALL + 1));
        assertThat(over.length).as("the stored object is small").isLessThan((int) SMALL);
        put(archive.key("exact"), exact, Map.of("sha256", Sha.of(exact)));
        put(archive.key("over"), over, Map.of("sha256", Sha.of(over)));

        assertThat(archive.readJson("exact")).hasSize((int) SMALL);
        assertThatThrownBy(() -> archive.readJson("over"))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("decompresses to more than " + SMALL + " bytes")
                .hasMessageContaining("over the limit of " + SMALL + " bytes (max-archive-size)");
    }

    private static byte[] json(long length) {
        byte[] bytes = new byte[(int) length];
        java.util.Arrays.fill(bytes, (byte) ' ');
        return bytes;
    }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(buffer)) {
            out.write(bytes);
        }
        return buffer.toByteArray();
    }

    /** SHA-256 hex of bytes, as the plugin records it. */
    private static final class Sha {
        static String of(byte[] bytes) {
            try {
                return java.util.HexFormat.of()
                        .formatHex(java.security.MessageDigest.getInstance("SHA-256")
                                .digest(bytes));
            } catch (java.security.NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
