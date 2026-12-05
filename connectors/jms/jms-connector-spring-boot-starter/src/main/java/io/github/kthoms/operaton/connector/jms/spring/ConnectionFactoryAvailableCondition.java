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
package io.github.kthoms.operaton.connector.jms.spring;

import jakarta.jms.ConnectionFactory;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.ConfigurationCondition;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Matches when the application has a {@code jakarta.jms.ConnectionFactory} bean, or at least one
 * {@code operaton.extensions.connector.jms.brokers.<name>.*} property is set (then a missing factory fails loudly at
 * startup instead of silently switching the integration off).
 */
class ConnectionFactoryAvailableCondition extends SpringBootCondition implements ConfigurationCondition {

    private static final String PREFIX = "operaton.extensions.connector.jms.brokers";

    /**
     * Evaluated when bean definitions are registered, not while the configuration classes are parsed: only then the
     * {@code @Bean} methods of the user's configuration classes are known.
     */
    @Override
    public ConfigurationPhase getConfigurationPhase() {
        return ConfigurationPhase.REGISTER_BEAN;
    }

    @Override
    public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
        if (Binder.get(context.getEnvironment())
                .bind(PREFIX, Bindable.mapOf(String.class, Object.class))
                .isBound()) {
            return ConditionOutcome.match(PREFIX + " is configured");
        }
        ListableBeanFactory beans = context.getBeanFactory();
        if (beans != null && beans.getBeanNamesForType(ConnectionFactory.class, true, false).length > 0) {
            return ConditionOutcome.match("a ConnectionFactory bean is defined");
        }
        return ConditionOutcome.noMatch("neither " + PREFIX + " nor a ConnectionFactory bean is defined");
    }
}
