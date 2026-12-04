/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import io.github.kthoms.operaton.plugin.mockitohelpers.fixtures.Exploding;
import io.github.kthoms.operaton.plugin.mockitohelpers.fixtures.PricingService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.mock.Mocks;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** Registration of arbitrary instances and mocks, and the lookup by name or type. */
@ExtendWith(MockitoHelpersExtension.class)
class ExpressionsTest {

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    RuntimeService runtimeService;

    /** A real delegate, registered as it is. */
    public static class MarkingDelegate implements JavaDelegate {
        @Override
        public void execute(DelegateExecution execution) {
            execution.setVariable("marked", execution.getProcessInstanceId());
        }
    }

    public static class First {}

    public static class Second {}

    static class NotPublic {}

    @Test
    @Deployment(resources = "bpmn/expression-flow.bpmn")
    void aMockedBeanIsCalledByAnExpression() {
        PricingService pricing = Expressions.registerMockInstance("pricingService", PricingService.class);
        when(pricing.priceFor("book")).thenReturn(42);

        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("expression-flow", java.util.Map.of("item", "book"));

        assertThat(runtimeService.getVariable(instance.getId(), "price")).isEqualTo(42);
        assertThat(mockingDetails(pricing).isMock()).isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/expression-flow.bpmn")
    void aMockRegisteredByTypeUsesTheUncapitalizedSimpleName() {
        PricingService pricing = Expressions.registerMockInstance(PricingService.class);
        when(pricing.priceFor("pen")).thenReturn(3);

        ProcessInstance instance =
                runtimeService.startProcessInstanceByKey("expression-flow", java.util.Map.of("item", "pen"));

        assertThat(runtimeService.getVariable(instance.getId(), "price")).isEqualTo(3);
        assertThat((Object) Expressions.getRegistered("pricingService")).isSameAs(pricing);
        assertThat((Object) Expressions.getRegistered(PricingService.class)).isSameAs(pricing);
    }

    @Test
    @Deployment(resources = "bpmn/delegate-flow.bpmn")
    void aRealInstanceIsRegisteredAsItIs() {
        DelegateExpressions.registerExecutionListenerMock("startListener");
        DelegateExpressions.registerExecutionListenerMock("endListener");
        DelegateExpressions.registerTaskListenerMock("reviewListener");
        MarkingDelegate delegate = Expressions.registerInstance("checkDelegate", new MarkingDelegate());

        ProcessInstance instance = runtimeService.startProcessInstanceByKey("delegate-flow");

        assertThat(runtimeService.getVariable(instance.getId(), "marked")).isEqualTo(instance.getId());
        assertThat((Object) Expressions.getRegistered("checkDelegate")).isSameAs(delegate);
    }

    @Test
    void anInstanceIsRegisteredUnderTheNameOfItsType() {
        MarkingDelegate delegate = Expressions.registerInstance(new MarkingDelegate());

        assertThat(Mocks.get("markingDelegate")).isSameAs(delegate);
    }

    @Test
    void aMockInstanceIsRegisteredUnderTheNameOfTheMockedType() {
        PricingService mock = Expressions.registerInstance(org.mockito.Mockito.mock(PricingService.class));

        assertThat(Mocks.get("pricingService")).isSameAs(mock);
    }

    @Test
    void newInstancesAreCreatedWithTheDefaultConstructor() {
        MarkingDelegate byName = Expressions.registerNewInstance("marker", MarkingDelegate.class);
        MarkingDelegate byType = Expressions.registerNewInstance(MarkingDelegate.class);

        assertThat(Mocks.get("marker")).isSameAs(byName);
        assertThat(Mocks.get("markingDelegate")).isSameAs(byType);
        assertThat(byName).isNotSameAs(byType);
    }

    @Test
    void nestedPublicStaticTypesAreRegisteredAsMocksOrAsNewInstances() {
        Expressions.registerMockInstancesForNestedTypes(ExpressionsTest.class);

        assertThat(mockingDetails(Mocks.get("first")).isMock()).isTrue();
        assertThat(mockingDetails(Mocks.get("second")).isMock()).isTrue();
        assertThat(Mocks.get("notPublic")).isNull();

        Expressions.reset();
        Expressions.registerNewInstancesForNestedTypes(ExpressionsTest.class);

        assertThat(Mocks.get("first")).isInstanceOf(First.class);
        assertThat(mockingDetails(Mocks.get("first")).isMock()).isFalse();
        assertThat(Mocks.get("markingDelegate")).isInstanceOf(MarkingDelegate.class);
    }

    @Test
    void severalTypesAreMockedAtOnce() {
        Expressions.registerMockInstances(PricingService.class, First.class);
        Expressions.registerMockInstances(java.util.List.of(Second.class));

        assertThat(Mocks.getMocks()).containsOnlyKeys("pricingService", "first", "second");
    }

    @Test
    void theNonNullFieldsOfAnInstanceAreRegisteredByTheNameOfTheirType() {
        class Holder {
            final PricingService pricing = org.mockito.Mockito.mock(PricingService.class);
            final First first = new First();
            final Second absent = null;
        }
        Holder holder = new Holder();

        Expressions.registerInstancesForFields(holder);

        assertThat(Mocks.getMocks()).containsOnlyKeys("pricingService", "first");
        assertThat(Mocks.get("pricingService")).isSameAs(holder.pricing);
        assertThat(Mocks.get("first")).isSameAs(holder.first);
    }

    @Test
    void staticFieldsAreNotRegisteredByFields() {
        class Holder {
            static final First CONSTANT = new First();
            final Second second = new Second();
        }

        Expressions.registerInstancesForFields(new Holder());

        assertThat(Mocks.getMocks()).containsOnlyKeys("second");
    }

    @Test
    void twoFieldsOfOneTypeAreRefusedAndNothingIsRegistered() {
        class Holder {
            final First one = new First();
            final First two = new First();
        }

        assertThatThrownBy(() -> Expressions.registerInstancesForFields(new Holder()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("fields one and two both map to 'first': register them by name");
        assertThat(Mocks.getMocks()).isEmpty();
    }

    @Test
    void resetEmptiesTheRegistry() {
        Expressions.registerInstance("a", "x");

        Expressions.reset();

        assertThat(Mocks.getMocks()).isEmpty();
    }

    @Test
    void invalidArgumentsAndMissingRegistrationsFailLoudly() {
        assertThatThrownBy(() -> Expressions.registerInstance(" ", "x"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("name must not be blank");
        assertThatThrownBy(() -> Expressions.registerInstance("a", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("instance must not be null");
        assertThatThrownBy(() -> Expressions.registerInstancesForFields(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Expressions.registerMockInstances((Class<?>[]) null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Expressions.getRegistered("nothing"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no instance registered for name=nothing");
        assertThatThrownBy(() -> Expressions.getRegistered(PricingService.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no instance registered for name=pricingService");
        assertThatThrownBy(() -> Expressions.registerNewInstance(PricingService.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("default constructor");
    }

    @Test
    void aFailingDefaultConstructorIsReportedWithItsCause() {
        assertThatThrownBy(() -> Expressions.registerNewInstance(Exploding.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("constructor failed");
    }
}
