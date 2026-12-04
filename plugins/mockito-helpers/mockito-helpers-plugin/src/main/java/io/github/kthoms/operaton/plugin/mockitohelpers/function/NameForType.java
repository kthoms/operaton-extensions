/*
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-mockito (Apache-2.0)
 * Original authors: Jan Galinski, Holisticon AG, and the camunda-platform-7-mockito contributors
 * Modifications Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.function;

import java.beans.Introspector;
import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.util.Set;

/**
 * Derives the expression name a bean is registered under: the value of a {@code @Named},
 * {@code @Component} or {@code @Service} annotation if present, otherwise the simple class name with a
 * lower-case first letter (the rule Spring uses for bean names). Aware of Mockito mock subclasses.
 */
public final class NameForType {

    private static final String MOCKITO_MARKER = "$MockitoMock$";

    private static final Set<String> NAME_ANNOTATIONS = Set.of(
            "jakarta.inject.Named",
            "javax.inject.Named",
            "org.springframework.stereotype.Component",
            "org.springframework.stereotype.Service");

    private NameForType() {}

    /**
     * @param instance an instance or a Mockito mock of the type
     * @return the expression name for the (non-mock) type of the instance
     */
    public static String juelNameFor(Object instance) {
        if (instance == null) {
            throw new IllegalArgumentException("instance must not be null");
        }
        Class<?> type = instance.getClass();
        while (type.getSimpleName().contains(MOCKITO_MARKER)) {
            Class<?> superclass = type.getSuperclass();
            if (superclass == Object.class && type.getInterfaces().length > 0) {
                // a mock of an interface: the mocked type is the first interface
                type = type.getInterfaces()[0];
                break;
            }
            type = superclass;
        }
        return juelNameFor(type);
    }

    /**
     * @param type the type of the bean
     * @return the expression name for the type
     */
    public static String juelNameFor(Class<?> type) {
        if (type == null) {
            throw new IllegalArgumentException("type must not be null");
        }
        for (Annotation annotation : type.getAnnotations()) {
            if (NAME_ANNOTATIONS.contains(annotation.annotationType().getName())) {
                String value = valueOf(annotation);
                if (!value.isBlank()) {
                    return value;
                }
            }
        }
        return Introspector.decapitalize(type.getSimpleName());
    }

    private static String valueOf(Annotation annotation) {
        try {
            return (String) annotation.annotationType().getMethod("value").invoke(annotation);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("cannot read the name of annotation " + annotation, e);
        }
    }
}
