/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static io.github.kthoms.operaton.plugin.mockitohelpers.function.NameForType.juelNameFor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class NameForTypeTest {

    static class CreditCheck {}

    static class URLDelegate {}

    @jakarta.inject.Named("jakartaName")
    static class JakartaNamed {}

    @javax.inject.Named("javaxName")
    static class JavaxNamed {}

    @org.springframework.stereotype.Service("serviceName")
    static class ServiceBean {}

    @org.springframework.stereotype.Component("componentName")
    static class ComponentBean {}

    @jakarta.inject.Named
    static class BlankNamed {}

    @org.springframework.stereotype.Component
    static class BlankComponent {}

    @Test
    void theNameOfANameAnnotationWins() {
        assertThat(juelNameFor(JakartaNamed.class)).isEqualTo("jakartaName");
        assertThat(juelNameFor(JavaxNamed.class)).isEqualTo("javaxName");
        assertThat(juelNameFor(ServiceBean.class)).isEqualTo("serviceName");
        assertThat(juelNameFor(ComponentBean.class)).isEqualTo("componentName");
    }

    @Test
    void aBlankAnnotationValueFallsBackToTheDecapitalizedSimpleName() {
        assertThat(juelNameFor(BlankNamed.class)).isEqualTo("blankNamed");
        assertThat(juelNameFor(BlankComponent.class)).isEqualTo("blankComponent");
    }

    @Test
    void theNameIsTheSimpleClassNameWithALowerCaseFirstLetter() {
        assertThat(juelNameFor(CreditCheck.class)).isEqualTo("creditCheck");
    }

    @Test
    void anAcronymPrefixIsKeptAsSpringDoes() {
        assertThat(juelNameFor(URLDelegate.class)).isEqualTo("URLDelegate");
    }

    @Test
    void aMockOfATypeHasTheNameOfTheType() {
        assertThat(juelNameFor(Mockito.mock(CreditCheck.class))).isEqualTo("creditCheck");
        assertThat(juelNameFor((Object) new CreditCheck())).isEqualTo("creditCheck");
    }

    @Test
    void aMockOfAnInterfaceHasTheNameOfTheInterface() {
        assertThat(juelNameFor(Mockito.mock(Runnable.class))).isEqualTo("runnable");
    }

    @Test
    void nullIsRefused() {
        assertThatThrownBy(() -> juelNameFor((Class<?>) null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> juelNameFor((Object) null)).isInstanceOf(IllegalArgumentException.class);
    }
}
