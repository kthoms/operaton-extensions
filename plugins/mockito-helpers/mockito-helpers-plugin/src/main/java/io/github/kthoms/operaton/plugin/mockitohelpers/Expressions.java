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
package io.github.kthoms.operaton.plugin.mockitohelpers;

import static io.github.kthoms.operaton.plugin.mockitohelpers.function.NameForType.juelNameFor;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.mockito.Mockito;
import org.operaton.bpm.engine.impl.mock.Mocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Type-safe access to the engine's mock registry ({@link Mocks}).
 *
 * <p>The registry belongs to the calling thread: mocks registered by a test are visible to the process
 * the test drives on the same thread, not to job executor threads (run jobs with
 * {@code managementService.executeJob} in the test). The default expression manager and the Spring
 * expression manager of a Spring-managed engine both resolve the registry, the Spring one ahead of the
 * Spring beans: a registered name shadows a bean of the same name (reset the registry after the test). No
 * engine configuration is needed. For JavaDelegates, ExecutionListeners and TaskListeners use
 * {@link DelegateExpressions}.
 */
public final class Expressions {

    private static final Logger LOG = LoggerFactory.getLogger(Expressions.class);

    private Expressions() {}

    /** Empties the registry of the calling thread. */
    public static void reset() {
        Mocks.reset();
    }

    /**
     * Registers a Mockito mock for every public static nested class of the parent class.
     *
     * @param parentClass the class to scan for nested public static types
     */
    public static void registerMockInstancesForNestedTypes(Class<?> parentClass) {
        findNestedClasses(parentClass).forEach(Expressions::registerMockInstance);
    }

    /**
     * Registers a new instance (default constructor) for every public static nested class of the parent
     * class.
     *
     * @param parentClass the class to scan for nested public static types
     */
    public static void registerNewInstancesForNestedTypes(Class<?> parentClass) {
        findNestedClasses(parentClass).forEach(Expressions::registerNewInstance);
    }

    /**
     * Registers the value of every non-null instance field under the expression name of the field's type
     * (see {@link io.github.kthoms.operaton.plugin.mockitohelpers.function.NameForType}). Static fields are
     * skipped.
     *
     * @param instance the instance whose fields are registered (a JUnit test, for example)
     * @throws IllegalStateException if two fields with a value map to the same name: register them by name
     */
    public static void registerInstancesForFields(Object instance) {
        if (instance == null) {
            throw new IllegalArgumentException("instance must not be null");
        }
        Map<String, Field> fieldsByName = new LinkedHashMap<>();
        Map<String, Object> valuesByName = new LinkedHashMap<>();
        for (Field field : instance.getClass().getDeclaredFields()) {
            if (field.isSynthetic() || Modifier.isStatic(field.getModifiers())) {
                continue;
            }
            Object value = readField(instance, field);
            if (value == null) {
                continue;
            }
            String name = juelNameFor(field.getType());
            Field other = fieldsByName.put(name, field);
            if (other != null) {
                String a = other.getName();
                String b = field.getName();
                throw new IllegalStateException("fields " + (a.compareTo(b) <= 0 ? a : b) + " and "
                        + (a.compareTo(b) <= 0 ? b : a) + " both map to '" + name
                        + "': register them by name");
            }
            valuesByName.put(name, value);
        }
        valuesByName.forEach(Expressions::registerInstance);
    }

    /**
     * @param types the types to mock and register, each under its expression name
     */
    public static void registerMockInstances(Class<?>... types) {
        if (types == null) {
            throw new IllegalArgumentException("types must not be null");
        }
        registerMockInstances(Arrays.asList(types));
    }

    /**
     * @param types the types to mock and register, each under its expression name
     */
    public static void registerMockInstances(Collection<Class<?>> types) {
        types.forEach(Expressions::registerMockInstance);
    }

    /**
     * Creates a Mockito mock of the type and registers it.
     *
     * @param name the expression name
     * @param type the type to mock
     * @return the registered mock
     */
    public static <T> T registerMockInstance(String name, Class<T> type) {
        return registerInstance(name, Mockito.mock(type));
    }

    /**
     * Creates a Mockito mock of the type and registers it under the type's expression name.
     *
     * @param type the type to mock
     * @return the registered mock
     */
    public static <T> T registerMockInstance(Class<T> type) {
        return registerMockInstance(juelNameFor(type), type);
    }

    /**
     * Creates an instance with the default constructor and registers it.
     *
     * @param name the expression name
     * @param type the type to instantiate
     * @return the registered instance
     */
    public static <T> T registerNewInstance(String name, Class<T> type) {
        return registerInstance(name, newInstance(type));
    }

    /**
     * Creates an instance with the default constructor and registers it under the type's expression
     * name.
     *
     * @param type the type to instantiate
     * @return the registered instance
     */
    public static <T> T registerNewInstance(Class<T> type) {
        return registerNewInstance(juelNameFor(type), type);
    }

    /**
     * Registers the instance under the expression name derived from its type.
     *
     * @param instance the instance or mock
     * @return the registered instance
     */
    public static <T> T registerInstance(T instance) {
        return registerInstance(juelNameFor(instance), instance);
    }

    /**
     * Registers the instance in the engine's mock registry, replacing an instance of the same name.
     *
     * @param name the expression name, as used in {@code ${name}}
     * @param instance the instance or mock
     * @return the registered instance
     */
    public static <T> T registerInstance(String name, T instance) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (instance == null) {
            throw new IllegalArgumentException("instance must not be null");
        }
        LOG.debug("registered instance: name={}, value={}", name, instance);
        Mocks.register(name, instance);
        return instance;
    }

    /**
     * @param name the expression name of the registered instance
     * @return the registered instance
     * @throws IllegalStateException if nothing is registered under the name
     */
    @SuppressWarnings("unchecked")
    public static <T> T getRegistered(String name) {
        Object registered = Mocks.get(name);
        if (registered == null) {
            throw new IllegalStateException("no instance registered for name=" + name);
        }
        return (T) registered;
    }

    /**
     * @param type the type whose expression name the instance is registered under
     * @return the registered instance
     * @throws IllegalStateException if nothing is registered under the type's name
     */
    public static <T> T getRegistered(Class<?> type) {
        return getRegistered(juelNameFor(type));
    }

    private static Collection<Class<?>> findNestedClasses(Class<?> parentClass) {
        List<Class<?>> result = new ArrayList<>();
        for (Class<?> nested : parentClass.getDeclaredClasses()) {
            int modifiers = nested.getModifiers();
            if (Modifier.isPublic(modifiers) && Modifier.isStatic(modifiers)) {
                result.add(nested);
            }
        }
        return result;
    }

    private static Object readField(Object instance, Field field) {
        try {
            field.setAccessible(true);
            return field.get(instance);
        } catch (IllegalAccessException | RuntimeException e) {
            throw new IllegalStateException("cannot read field " + field + " of " + instance.getClass(), e);
        }
    }

    private static <T> T newInstance(Class<T> type) {
        try {
            Constructor<T> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException e) {
            throw new IllegalArgumentException(
                    "cannot create an instance of " + type + " with its default constructor", e);
        } catch (InvocationTargetException e) {
            throw new IllegalArgumentException("the default constructor of " + type + " failed", e.getCause());
        }
    }
}
