/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.cibseven.bpm.engine.identity.Picture;
import org.junit.jupiter.api.Test;

/** {@code Picture} is a plain data holder, as in CIB seven 2.2.0. */
class PictureTest {

    private final byte[] bytes = {1, 2, 3, 4};

    @Test
    void gettersReturnWhatTheConstructorGot() {
        Picture picture = new Picture(bytes, "image/png");

        assertThat(picture.getBytes()).isSameAs(bytes);
        assertThat(picture.getMimeType()).isEqualTo("image/png");
    }

    @Test
    void inputStreamReadsTheBytes() throws IOException {
        try (var in = new Picture(bytes, "image/png").getInputStream()) {
            assertThat(in.readAllBytes()).containsExactly(bytes);
        }
    }
}
