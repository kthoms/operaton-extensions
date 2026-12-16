/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp.spring;

import io.github.kthoms.operaton.connector.sftp.SftpServerRegistry;
import io.github.kthoms.operaton.connector.sftp.inbound.SftpInboundPoller;
import io.github.kthoms.operaton.connector.sftp.inbound.SftpInboundSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.context.SmartLifecycle;

/**
 * Builds the inbound pollers from the properties when the bean is created (invalid settings stop
 * the application) and starts and stops them with the application context.
 */
public class SftpInboundPollers implements SmartLifecycle {

    private final List<SftpInboundPoller> pollers = new ArrayList<>();
    private volatile boolean running;

    public SftpInboundPollers(
            SftpServerRegistry registry, SftpConnectorProperties properties, RuntimeService runtimeService) {
        for (Map.Entry<String, SftpConnectorProperties.Inbound> entry :
                properties.getInbound().entrySet()) {
            SftpConnectorProperties.Inbound in = entry.getValue();
            if (!in.isEnabled()) {
                continue;
            }
            SftpInboundSettings settings = SftpInboundSettings.builder(entry.getKey())
                    .directory(in.getDirectory())
                    .glob(in.getGlob())
                    .regex(in.getRegex())
                    .depth(in.getDepth())
                    .stablePolls(in.getStablePolls())
                    .pollInterval(in.getPollInterval())
                    .claimTimeout(in.getClaimTimeout())
                    .batchSize(in.getBatchSize())
                    .completion(in.getCompletion())
                    .processedDirectory(in.getProcessedDirectory())
                    .failedDirectory(in.getFailedDirectory())
                    .markSuffix(in.getMarkSuffix())
                    .failedSuffix(in.getFailedSuffix())
                    .ignoreSuffixes(in.getIgnoreSuffixes())
                    .maxAttempts(in.getMaxAttempts())
                    .content(in.getContent())
                    .maxFileSize(in.getMaxFileSize())
                    .variablePrefix(in.getVariablePrefix())
                    .processDefinitionKey(in.getProcessDefinitionKey())
                    .messageName(in.getMessageName())
                    .businessKeyPattern(in.getBusinessKeyPattern())
                    .build();
            pollers.add(new SftpInboundPoller(
                    registry.server(in.getServer()), settings, runtimeService, registry.stringVariableLimit()));
        }
    }

    /** The pollers, started and stopped with the application. */
    public List<SftpInboundPoller> getPollers() {
        return List.copyOf(pollers);
    }

    @Override
    public void start() {
        pollers.forEach(SftpInboundPoller::start);
        running = true;
    }

    @Override
    public void stop() {
        pollers.forEach(SftpInboundPoller::close);
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
