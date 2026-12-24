/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class NameMapTest {

    private final NameMap cibseven = new NameMap("org.cibseven", "Camunda", "org.operaton");

    @Test
    void labelPrefixRenamed() {
        assertThat(cibseven.toOperaton("org/cibseven/bpm/engine/form/CamundaFormField"))
                .isEqualTo("org/operaton/bpm/engine/form/OperatonFormField");
        assertThat(cibseven.toOperaton("org/cibseven/bpm/engine/TaskService"))
                .isEqualTo("org/operaton/bpm/engine/TaskService");
        assertThat(cibseven.toOperaton("org/cibseven/bpm/engine/Outer$CamundaInner"))
                .isEqualTo("org/operaton/bpm/engine/Outer$OperatonInner");
        // only a prefix is renamed, never an infix
        assertThat(cibseven.toOperaton("org/cibseven/bpm/engine/BpmnCamundaThing"))
                .isEqualTo("org/operaton/bpm/engine/BpmnCamundaThing");
        // the package prefix must match whole segments
        assertThat(cibseven.isForeign("org/cibsevenfoo/X")).isFalse();
        assertThatThrownBy(() -> cibseven.toOperaton("java/lang/String"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("java/lang/String");

        NameMap fluxnova = new NameMap("org.finos.fluxnova", "Fluxnova", "org.operaton");
        assertThat(fluxnova.toOperaton("org/finos/fluxnova/bpm/engine/FluxnovaFormField"))
                .isEqualTo("org/operaton/bpm/engine/OperatonFormField");
    }

    @Test
    void methodRenamedWhenOnlyLabelVariantExists() {
        ApiModel model = ApiModel.load(List.of(TestSupport.testClasses()));
        NameMap fixtures = new NameMap("fixture.foreign", "Camunda", "fixture.operaton");
        List<ApiModel.MethodInfo> operaton =
                model.require("fixture/operaton/api/TaskQuery").methods();
        ApiModel.ClassInfo foreign = model.require("fixture/foreign/api/TaskQuery");

        assertThat(fixtures.match(foreign.method("taskCamundaFormKey"), operaton))
                .hasValueSatisfying(m -> assertThat(m.name()).isEqualTo("taskOperatonFormKey"));
        assertThat(fixtures.match(foreign.method("taskId"), operaton))
                .hasValueSatisfying(m -> assertThat(m.name()).isEqualTo("taskId"));
        assertThat(fixtures.match(
                        model.require("fixture/foreign/api/TaskService").method("unknownOperation"),
                        model.require("fixture/operaton/api/TaskService").methods()))
                .isEmpty();
        assertThat(fixtures.renameMethod("getCamundaFormKey")).isEqualTo("getOperatonFormKey");
    }
}
