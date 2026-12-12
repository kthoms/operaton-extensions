/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty.example;

import io.github.kthoms.operaton.connector.pagerduty.PagerDutyConfig;
import io.github.kthoms.operaton.connector.pagerduty.PagerDutyPlugin;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ExampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExampleApplication.class, args);
    }

    @Bean
    PagerDutyPlugin pagerDutyPlugin(
            @Value("${pagerduty.routing-key}") String routingKey, @Value("${pagerduty.base-url}") String baseUrl) {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey(routingKey);
        config.setBaseUrl(baseUrl);
        PagerDutyPlugin plugin = new PagerDutyPlugin();
        plugin.setConfig(config);
        return plugin;
    }
}
