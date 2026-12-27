/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngineException;

/**
 * The class loaders are tried in Operaton's order; a class no loader can link because a Fluxnova 7 type is missing fails
 * loudly, naming the type; any other linkage error is left to Operaton.
 */
class ForeignCallbacksLinkageTest {

    /** Defines {@code reference.NeedsMissingType} itself and cannot see the type named {@code hidden}. */
    private static final class HidingLoader extends ClassLoader {
        private final String hidden;

        HidingLoader(String hidden) {
            super(ForeignCallbacksLinkageTest.class.getClassLoader());
            this.hidden = hidden;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals(hidden)) {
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

    private static final String FLUXNOVA_TYPE = "org.finos.fluxnova.bpm.engine.delegate.JavaDelegate";

    @Test
    void aClassNoLoaderCanLinkFailsNamingTheMissingFluxnovaType() {
        assertThatThrownBy(() -> ForeignCallbacks.isForeignClass(
                        "reference.NeedsMissingType",
                        ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR,
                        "work",
                        List.of(new HidingLoader(FLUXNOVA_TYPE))))
                .isInstanceOf(ProcessEngineException.class)
                .hasMessage("Fluxnova 7 bridge: class reference.NeedsMissingType of element work cannot be linked at"
                        + " deployment, a type it needs is missing: org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;"
                        + " the Fluxnova 7 bridge does not provide it")
                .hasCauseInstanceOf(NoClassDefFoundError.class);
    }

    @Test
    void aLaterLoaderThatLinksTheClassWins() {
        assertThat(ForeignCallbacks.isForeignClass(
                        "reference.NeedsMissingType",
                        ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR,
                        "work",
                        List.of(new HidingLoader(FLUXNOVA_TYPE), ForeignCallbacksLinkageTest.class.getClassLoader())))
                .isTrue();
    }

    @Test
    void aMissingTypeThatIsNotFluxnovaIsLeftToOperatonAsWithoutTheBridge() {
        assertThat(ForeignCallbacks.isForeignClass(
                        "reference.NeedsMissingType",
                        ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR,
                        "work",
                        List.of(new HidingLoader("reference.MissingType"))))
                .isFalse();
    }

    @Test
    void aClassNoLoaderFindsIsLeftToOperaton() {
        assertThat(ForeignCallbacks.isForeignClass(
                        "reference.DoesNotExist",
                        ForeignCallbacks.Kind.ACTIVITY_BEHAVIOR,
                        "work",
                        List.of(new HidingLoader(FLUXNOVA_TYPE))))
                .isFalse();
    }
}
