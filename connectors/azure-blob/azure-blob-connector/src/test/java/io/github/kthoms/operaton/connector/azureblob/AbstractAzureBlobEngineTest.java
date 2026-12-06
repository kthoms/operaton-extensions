/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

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
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the Azure Blob
 * plugin pointing at Azurite, see {@code operaton.cfg.xml}.
 */
abstract class AbstractAzureBlobEngineTest {

    static final String CONTAINER;
    static final String OTHER_CONTAINER;

    static {
        AzuriteSupport.ensureStarted();
        CONTAINER = AzuriteSupport.newContainer();
        OTHER_CONTAINER = AzuriteSupport.newContainer();
        System.setProperty("azureblob.test.container", CONTAINER);
        System.setProperty("azureblob.test.container2", OTHER_CONTAINER);
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("azure-blob-test");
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

    static byte[] getBlob(String container, String key) {
        return AzuriteSupport.adminContainer(container)
                .getBlobClient(key)
                .downloadContent()
                .toBytes();
    }

    static void putBlob(String container, String key, byte[] content) {
        AzuriteSupport.adminContainer(container)
                .getBlobClient(key)
                .getBlockBlobClient()
                .upload(com.azure.core.util.BinaryData.fromBytes(content), true);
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
