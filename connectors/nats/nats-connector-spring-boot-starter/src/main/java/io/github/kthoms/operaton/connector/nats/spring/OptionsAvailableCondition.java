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
package io.github.kthoms.operaton.connector.nats.spring;

import io.nats.client.Options;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.ConfigurationCondition;
import org.springframework.core.type.AnnotatedTypeMetadata;

/** Matches when {@code operaton.extensions.connector.nats.servers} is configured or an {@link Options} bean exists. */
class OptionsAvailableCondition extends SpringBootCondition implements ConfigurationCondition {

    private static final String PREFIX = "operaton.extensions.connector.nats.servers";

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
        if (beans != null && beans.getBeanNamesForType(Options.class, true, false).length > 0) {
            return ConditionOutcome.match("an io.nats.client.Options bean is defined");
        }
        return ConditionOutcome.noMatch("neither " + PREFIX + " nor an io.nats.client.Options bean is defined");
    }
}
