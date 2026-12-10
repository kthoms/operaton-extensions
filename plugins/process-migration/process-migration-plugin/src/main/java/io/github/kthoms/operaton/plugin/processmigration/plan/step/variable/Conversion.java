/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/plan/step/variable/Conversion.java (Apache-2.0)
 * Changes: adapted to org.operaton.
 */
package io.github.kthoms.operaton.plugin.processmigration.plan.step.variable;

import java.util.function.UnaryOperator;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Defines how a variable's type and value are converted. Must not return {@code null}. Object values
 * arrive serialized, not deserialized ({@code ObjectValue#isDeserialized()} is false), so a class that
 * the migrating node does not have does not stop the migration; deserialize explicitly when needed.
 */
public interface Conversion extends UnaryOperator<TypedValue> {

    Conversion ID = value -> value;
}
