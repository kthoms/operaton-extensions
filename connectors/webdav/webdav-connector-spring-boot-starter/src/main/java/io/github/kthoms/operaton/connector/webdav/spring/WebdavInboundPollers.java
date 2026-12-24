/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.spring;

import io.github.kthoms.operaton.connector.webdav.WebdavServerRegistry;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundPoller;
import io.github.kthoms.operaton.connector.webdav.inbound.WebdavInboundSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.context.SmartLifecycle;

/**
 * Builds the inbound pollers from the properties when the bean is created (invalid settings stop
 * the application) and starts and stops them with the application context.
 */
public class WebdavInboundPollers implements SmartLifecycle {

    private final List<WebdavInboundPoller> pollers = new ArrayList<>();
    private volatile boolean running;

    public WebdavInboundPollers(
            WebdavServerRegistry registry, WebdavProperties properties, RuntimeService runtimeService) {
        for (Map.Entry<String, WebdavProperties.Inbound> entry :
                properties.getInbound().entrySet()) {
            WebdavProperties.Inbound in = entry.getValue();
            if (!in.isEnabled()) {
                continue;
            }
            WebdavInboundSettings settings = WebdavInboundSettings.builder(entry.getKey())
                    .directory(in.getDirectory())
                    .glob(in.getGlob())
                    .regex(in.getRegex())
                    .depth(in.getDepth())
                    .stablePolls(in.getStablePolls())
                    .pollInterval(in.getPollInterval())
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
            pollers.add(new WebdavInboundPoller(registry, in.getServer(), settings, runtimeService));
        }
    }

    /** The pollers, started and stopped with the application. */
    public List<WebdavInboundPoller> getPollers() {
        return List.copyOf(pollers);
    }

    @Override
    public void start() {
        pollers.forEach(WebdavInboundPoller::start);
        running = true;
    }

    @Override
    public void stop() {
        pollers.forEach(WebdavInboundPoller::close);
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
