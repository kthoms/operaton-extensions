/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.camel.spring;

import io.github.kthoms.operaton.connector.camel.CamelSendDelegate;
import io.github.kthoms.operaton.connector.camel.CamelSender;
import io.github.kthoms.operaton.connector.camel.CamelService;
import io.github.kthoms.operaton.connector.camel.CamelServiceImpl;
import io.github.kthoms.operaton.connector.camel.OperatonBpmComponent;
import org.apache.camel.CamelContext;
import org.operaton.bpm.engine.ProcessEngine;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Wires the Operaton Apache Camel connector into Spring Boot: the {@code operaton-bpm} component (Camel finds it by
 * its bean name in the Spring registry), the {@link CamelSender} on the application's {@link CamelContext}, the
 * expression bean {@code camel} ({@link CamelService}, {@code ${camel.sendTo('direct:x')}}) and the delegate bean
 * {@code camelSend} ({@code operaton:delegateExpression="${camelSend}"}). Switched off with
 * {@code operaton.extensions.connector.camel.enabled=false}.
 */
@AutoConfiguration(
        afterName = {
            "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration",
            "org.apache.camel.spring.boot.CamelAutoConfiguration"
        })
@ConditionalOnClass({CamelContext.class, ProcessEngine.class, OperatonBpmComponent.class})
@ConditionalOnProperty(prefix = "operaton.extensions.connector.camel", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(CamelConnectorProperties.class)
public class CamelConnectorAutoConfiguration {

    /** Camel resolves the component {@code operaton-bpm} by this bean name. */
    @Bean(name = "operaton-bpm")
    @ConditionalOnMissingBean(name = "operaton-bpm")
    OperatonBpmComponent operatonBpmComponent(ProcessEngine processEngine, CamelConnectorProperties properties) {
        return new OperatonBpmComponent(processEngine, properties.getStringVariableLimit());
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    CamelSender camelSender(CamelContext camelContext, CamelConnectorProperties properties) {
        return new CamelSender(camelContext, properties.getAllowedSchemes());
    }

    @Bean(name = "camel")
    @ConditionalOnMissingBean(name = "camel")
    CamelService camel(CamelSender sender) {
        return new CamelServiceImpl(sender);
    }

    @Bean(name = "camelSend")
    @ConditionalOnMissingBean(name = "camelSend")
    CamelSendDelegate camelSend(CamelSender sender, CamelConnectorProperties properties) {
        return new CamelSendDelegate(sender, properties.getStringVariableLimit());
    }
}
