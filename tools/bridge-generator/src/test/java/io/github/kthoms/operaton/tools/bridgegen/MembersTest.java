/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class MembersTest {

    @Test
    void diamondPrefersTheMostSpecificDeclaration() {
        ApiModel model = ApiModel.load(List.of(Path.of("target/test-classes")));
        List<Members.Resolved> members = Members.collect(model, model.require("fixture/foreign/diamond/Root"));

        assertThat(members).hasSize(1);
        Members.Resolved name = members.get(0);
        // Root extends Named, Labelled: Named#name() is reached first, Labelled's default overrides it
        assertThat(name.declaring().binaryName()).isEqualTo("fixture.foreign.diamond.Labelled");
        assertThat(name.method().isAbstract()).isFalse();
    }
}
