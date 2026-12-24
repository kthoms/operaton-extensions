/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.tools.bridgegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;

class DeclarationWriterTest {

    private final TestSupport.Generated gen = TestSupport.api();

    private Class<?> generated(String name) throws ClassNotFoundException {
        Class<?> c = gen.isolated().loadClass(name);
        assertThat(c.getClassLoader()).isNotSameAs(getClass().getClassLoader());
        return c;
    }

    @Test
    void interfaceWithGenericsDefaultAndStaticMethodsRoundTrips() throws Exception {
        for (Class<?> original : new Class<?>[] {
            fixture.foreign.api.Query.class,
            fixture.foreign.api.TaskQuery.class,
            fixture.foreign.api.TaskService.class,
            fixture.foreign.api.Task.class,
            fixture.foreign.api.DelegateExecution.class
        }) {
            assertThat(Reflect.signature(generated(original.getName())))
                    .as(original.getName())
                    .isEqualTo(Reflect.signature(original));
        }
        assertThat(gen.result.read("fixture/foreign/api/TaskService.java")).startsWith(TestSupport.HEADER);
    }

    @Test
    void annotationKeepsRetentionAndTarget() throws Exception {
        Class<?> bridged = generated("fixture.foreign.api.Bridged");
        assertThat(bridged.isAnnotation()).isTrue();
        assertThat(bridged.getAnnotation(Retention.class).value()).isEqualTo(RetentionPolicy.RUNTIME);
        assertThat(bridged.getAnnotation(Target.class).value()).containsExactly(ElementType.TYPE, ElementType.METHOD);
        assertThat(bridged.isAnnotationPresent(Documented.class)).isTrue();
        assertThat(bridged.getMethod("value").getDefaultValue()).isEqualTo("x");
        assertThat((int[]) bridged.getMethod("ranks").getDefaultValue()).containsExactly(1, 2);
        assertThat(((Enum<?>) bridged.getMethod("priority").getDefaultValue()).name())
                .isEqualTo("HIGH");
        assertThat(bridged.getMethod("type").getDefaultValue()).isEqualTo(Object.class);
        assertThat(bridged.getMethod("noDefault").getDefaultValue()).isNull();
        assertThat(Reflect.methods(bridged)).isEqualTo(Reflect.methods(fixture.foreign.api.Bridged.class));
    }

    @Test
    void defaultMethodThrowsUnlessFacadeOverrides() throws Exception {
        // the declaration: a default method body throws NotImplemented
        Class<?> task = generated("fixture.foreign.api.Task");
        InvocationHandler handler = (proxy, method, args) -> InvocationHandler.invokeDefault(proxy, method, args);
        Object proxy = Proxy.newProxyInstance(task.getClassLoader(), new Class<?>[] {task}, handler);
        assertThatThrownBy(() -> task.getMethod("describe").invoke(proxy))
                .cause()
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the fixture bridge: Task#describe");
        Class<?> service = generated("fixture.foreign.api.TaskService");
        assertThatThrownBy(() -> service.getMethod("noop").invoke(null))
                .cause()
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the fixture bridge: TaskService#noop");

        // the facade: overrides describe() (the Operaton Task has it), leaves foreignOnly() to the interface
        gen.registerAll();
        fixture.foreign.api.Task facade =
                fixture.core.Bridge.toForeign(new OperatonFakes.FakeTask("7"), fixture.foreign.api.Task.class);
        assertThat(facade.describe()).isEqualTo("operaton task 7");
        assertThat(facade.foreignOnly()).isEqualTo("foreign only");
        assertThat(facade.getClass().getDeclaredMethod("describe").getDeclaringClass())
                .isEqualTo(facade.getClass());
        assertThatThrownBy(() -> facade.getClass().getDeclaredMethod("foreignOnly"))
                .isInstanceOf(NoSuchMethodException.class);
    }

    @Test
    void constantsKeepValues() throws Exception {
        Class<?> generated = generated("fixture.foreign.api.TaskService");
        int compared = 0;
        for (Field original : fixture.foreign.api.TaskService.class.getDeclaredFields()) {
            Field copy = generated.getDeclaredField(original.getName());
            assertThat(copy.getModifiers()).isEqualTo(original.getModifiers());
            assertThat(copy.getGenericType()).isEqualTo(original.getGenericType());
            assertThat(copy.get(null)).as(original.getName()).isEqualTo(original.get(null));
            compared++;
        }
        assertThat(compared).isEqualTo(9);
        assertThat(generated.getDeclaredFields()).hasSize(9);
        Class<?> configuration = generated("fixture.foreign.api.ProcessEngineConfiguration");
        Field dbSchema = configuration.getField("DB_SCHEMA_UPDATE_TRUE");
        assertThat(Modifier.isFinal(dbSchema.getModifiers())).isTrue();
        assertThat(dbSchema.get(null)).isEqualTo("true");
    }

    @Test
    void callbackInterfaceInExcludedPackageDeclared() throws Exception {
        Class<?> delegate = generated("fixture.foreign.api.impl.delegate.JavaDelegate");
        assertThat(Reflect.signature(delegate))
                .isEqualTo(Reflect.signature(fixture.foreign.api.impl.delegate.JavaDelegate.class));
        assertThat(delegate.getMethod("execute", generated("fixture.foreign.api.DelegateExecution"))
                        .getExceptionTypes())
                .containsExactly(Exception.class);
        // the rest of the excluded package is not declared unless the closure needs it (TaskEntity, named by the API)
        assertThat(Files.exists(gen.result.file("fixture/foreign/api/impl/Internal.java")))
                .isFalse();
        assertThat(gen.result.read("../foreign-public-types.txt"))
                .doesNotContain("impl")
                .contains("fixture.foreign.api.TaskService\n");
    }
}
