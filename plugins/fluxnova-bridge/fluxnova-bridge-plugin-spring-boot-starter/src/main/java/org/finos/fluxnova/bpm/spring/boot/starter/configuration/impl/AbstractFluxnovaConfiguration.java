// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Ported from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0 (method bodies).
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.spring.boot.starter.configuration.impl;

import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Supplier;
import org.finos.fluxnova.bpm.spring.boot.starter.util.SpringBootProcessEnginePlugin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Fluxnova 7's base of the Spring Boot starter's configuration beans, which extensions subclass to change the engine
 * configuration in {@code preInit(SpringProcessEngineConfiguration)}: such a bean is a Fluxnova 7 plugin bean, which the
 * bridge's starter adds to the bridge plugin. Fluxnova 7's {@code camundaBpmProperties} (the {@code fluxnova.bpm.*}
 * properties, which Operaton's starter does not read) and {@code LOG} (Fluxnova 7's starter logger) are not declared:
 * a subclass that uses one fails with {@code NoSuchFieldError}.
 */
public class AbstractFluxnovaConfiguration extends SpringBootProcessEnginePlugin {

    protected final Logger logger = LoggerFactory.getLogger(getClass());

    public AbstractFluxnovaConfiguration() {
        super();
    }

    protected static Supplier<IllegalStateException> fail(String message) {
        return () -> new IllegalStateException(message);
    }

    protected String createToString(Map<String, Object> attributes) {
        StringJoiner joiner = new StringJoiner(",", getClass().getSimpleName() + "[", "]");
        attributes.entrySet().forEach(entry -> joiner.add(entry.getKey() + "=" + entry.getValue()));
        return joiner.toString();
    }
}
