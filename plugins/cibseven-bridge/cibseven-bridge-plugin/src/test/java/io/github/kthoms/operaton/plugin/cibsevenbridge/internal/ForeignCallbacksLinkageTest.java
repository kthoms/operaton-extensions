/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngineException;

/** The class loaders are tried in Operaton's order; a class no loader can link fails loudly, naming the type. */
class ForeignCallbacksLinkageTest {

    /** Defines {@code reference.NeedsMissingType} itself and cannot see {@code reference.MissingType}. */
    private static final class HidingLoader extends ClassLoader {
        HidingLoader() {
            super(ForeignCallbacksLinkageTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals("reference.MissingType")) {
                throw new ClassNotFoundException(name);
            }
            if (name.equals("reference.NeedsMissingType")) {
                synchronized (getClassLoadingLock(name)) {
                    Class<?> loaded = findLoadedClass(name);
                    if (loaded == null) {
                        try (InputStream in = getParent().getResourceAsStream("reference/NeedsMissingType.class")) {
                            byte[] bytes = in.readAllBytes();
                            loaded = defineClass(name, bytes, 0, bytes.length);
                        } catch (IOException e) {
                            throw new ClassNotFoundException(name, e);
                        }
                    }
                    return loaded;
                }
            }
            return super.loadClass(name, resolve);
        }
    }

    @Test
    void aClassNoLoaderCanLinkFailsNamingTheMissingType() {
        assertThatThrownBy(() -> ForeignCallbacks.isForeignClass(
                        "reference.NeedsMissingType",
                        ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR,
                        "work",
                        List.of(new HidingLoader())))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessage("CIB seven bridge: class reference.NeedsMissingType of element work cannot be linked at"
                        + " deployment, a type it needs is missing: reference.MissingType; the CIB seven bridge does"
                        + " not provide it")
                .hasCauseInstanceOf(NoClassDefFoundError.class);
    }

    @Test
    void aLaterLoaderThatLinksTheClassWins() {
        assertThat(ForeignCallbacks.isForeignClass(
                        "reference.NeedsMissingType",
                        ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR,
                        "work",
                        List.of(new HidingLoader(), ForeignCallbacksLinkageTest.class.getClassLoader())))
                .isTrue();
    }

    @Test
    void aClassNoLoaderFindsIsLeftToOperaton() {
        assertThat(ForeignCallbacks.isForeignClass(
                        "reference.DoesNotExist",
                        ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR,
                        "work",
                        List.of(new HidingLoader())))
                .isFalse();
    }
}
