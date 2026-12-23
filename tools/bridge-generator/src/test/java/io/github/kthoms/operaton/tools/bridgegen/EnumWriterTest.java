/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;

import fixture.core.Bridge;
import java.lang.reflect.Field;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class EnumWriterTest {

    private final TestSupport.Generated gen = TestSupport.api();

    @Test
    void convertsByNameAndKeepsFieldValues() throws Exception {
        Class<?> generated = gen.isolated().loadClass("fixture.foreign.api.Priority");
        assertThat(generated.isEnum()).isTrue();
        assertThat(Arrays.stream(generated.getEnumConstants()).map(e -> ((Enum<?>) e).name()))
                .containsExactly("LOW", "HIGH", "NONE");
        for (String fieldName : new String[] {"code", "weight"}) {
            Field copy = generated.getDeclaredField(fieldName);
            Field original = fixture.foreign.api.Priority.class.getDeclaredField(fieldName);
            assertThat(copy.getModifiers()).isEqualTo(original.getModifiers());
            copy.setAccessible(true);
            original.setAccessible(true);
            for (int i = 0; i < 3; i++) {
                assertThat(copy.get(generated.getEnumConstants()[i]))
                        .as(fieldName + " of " + i)
                        .isEqualTo(original.get(fixture.foreign.api.Priority.values()[i]));
            }
        }

        gen.registerAll();
        assertThat(Bridge.toForeign(fixture.operaton.api.Priority.HIGH, fixture.foreign.api.Priority.class))
                .isSameAs(fixture.foreign.api.Priority.HIGH);
        assertThat(Bridge.toOperaton(fixture.foreign.api.Priority.NONE, fixture.operaton.api.Priority.class))
                .isSameAs(fixture.operaton.api.Priority.NONE);
    }
}
