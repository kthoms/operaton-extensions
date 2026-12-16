/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the Google Cloud Storage
 * plugin pointing at fake-gcs-server, see {@code operaton.cfg.xml}.
 */
abstract class AbstractGcsEngineTest {

    static final String BUCKET;
    static final String OTHER_BUCKET;

    static {
        FakeGcsSupport.ensureStarted();
        BUCKET = FakeGcsSupport.newBucket();
        OTHER_BUCKET = FakeGcsSupport.newBucket();
        System.setProperty("gcs.test.bucket", BUCKET);
        System.setProperty("gcs.test.bucket2", OTHER_BUCKET);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("gcs-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    static ProcessInstance start(String processKey, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(processKey, variables);
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }

    static byte[] getObject(String bucket, String key) {
        return FakeGcsSupport.read(bucket, key);
    }

    static void putObject(String bucket, String key, byte[] content) {
        FakeGcsSupport.write(bucket, key, content);
    }

    static byte[] download(String url) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = HttpClient.newHttpClient()
                .send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IOException("GET " + url + " returned " + response.statusCode());
        }
        return response.body();
    }
}
