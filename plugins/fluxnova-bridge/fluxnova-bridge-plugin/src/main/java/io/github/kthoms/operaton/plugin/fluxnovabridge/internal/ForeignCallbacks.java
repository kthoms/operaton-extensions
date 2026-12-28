/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.internal;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.bpmn.parser.FieldDeclaration;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.util.ClassDelegateUtil;
import org.operaton.bpm.engine.impl.util.ClassLoaderUtil;
import org.operaton.bpm.engine.impl.util.ReflectUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Recognizes Fluxnova 7 callbacks (delegates, listeners, variable mappings) and converts them to Operaton's. */
final class ForeignCallbacks {

    private static final Logger LOG = LoggerFactory.getLogger(ForeignCallbacks.class);

    /** Where a callback is used, with the Fluxnova 7 types Operaton accepts there, in Operaton's order. */
    enum Kind {
        ACTIVITY_BEHAVIOR(org.finos.fluxnova.bpm.engine.delegate.JavaDelegate.class),
        EXECUTION_LISTENER(
                org.finos.fluxnova.bpm.engine.delegate.ExecutionListener.class,
                org.finos.fluxnova.bpm.engine.delegate.JavaDelegate.class),
        TASK_LISTENER(org.finos.fluxnova.bpm.engine.delegate.TaskListener.class),
        CASE_EXECUTION_LISTENER(org.finos.fluxnova.bpm.engine.delegate.CaseExecutionListener.class),
        CASE_VARIABLE_LISTENER(org.finos.fluxnova.bpm.engine.delegate.CaseVariableListener.class),
        VARIABLE_MAPPING(org.finos.fluxnova.bpm.engine.delegate.DelegateVariableMapping.class);

        private final List<Class<?>> foreignTypes;

        Kind(Class<?>... foreignTypes) {
            this.foreignTypes = List.of(foreignTypes);
        }

        /** Whether the class implements one of this kind's Fluxnova 7 types. */
        boolean matches(Class<?> type) {
            for (Class<?> foreignType : foreignTypes) {
                if (foreignType.isAssignableFrom(type)) {
                    return true;
                }
            }
            return false;
        }
    }

    private ForeignCallbacks() {}

    /**
     * Whether {@code className} implements a Fluxnova 7 type of {@code kind}. The class is looked up with the class
     * loaders the engine uses for delegate classes, in its order ({@code ReflectUtil.loadClass}: the configuration's
     * class loader, the thread context class loader, the engine's own), but without initializing it: deploying never
     * runs a delegate's static initializer, with or without the bridge. A class that cannot be found then is left to
     * Operaton (it fails or succeeds there exactly as without the bridge), logged at INFO naming the element. A class
     * that is found but cannot be linked ({@link LinkageError}: a type it needs is missing, typically a Fluxnova 7 type
     * the bridge does not provide) fails the deployment with a {@link ProcessEngineException} naming the element, the
     * class and the missing type.
     *
     * @throws ProcessEngineException when the class is found but a type it needs is missing
     */
    static boolean isForeignClass(String className, Kind kind, String elementId) {
        return isForeignClass(className, kind, elementId, engineClassLoaders());
    }

    /** {@link #isForeignClass(String, Kind, String)} over the given class loaders, tried in order. */
    static boolean isForeignClass(String className, Kind kind, String elementId, List<ClassLoader> loaders) {
        Throwable firstFailure = null;
        LinkageError linkageFailure = null;
        for (ClassLoader loader : loaders) {
            try {
                return kind.matches(Class.forName(className, false, loader));
            } catch (ClassNotFoundException notHere) {
                if (firstFailure == null) {
                    firstFailure = notHere;
                }
            } catch (LinkageError linkage) {
                // a later class loader may still link the class: fail only when none does. Only a missing Fluxnova 7
                // type is the bridge's to report; any other linkage error is left to Operaton, as without the bridge.
                if (missingForeignType(linkage) != null) {
                    if (linkageFailure == null) {
                        linkageFailure = linkage;
                    }
                } else if (firstFailure == null) {
                    firstFailure = linkage;
                }
            }
        }
        if (linkageFailure != null) {
            String missing = missingForeignType(linkageFailure);
            throw new ProcessEngineException(
                    "Fluxnova 7 bridge: class " + className + " of element " + elementId
                            + " cannot be linked at deployment, a type it needs is missing: " + missing
                            + "; the Fluxnova 7 bridge does not provide it",
                    linkageFailure);
        }
        LOG.info(
                "Fluxnova 7 bridge: class {} of element {} cannot be loaded at deployment, left to Operaton: {}",
                className,
                elementId,
                firstFailure == null ? "no class loader available" : firstFailure.toString());
        return false;
    }

    /** The Fluxnova 7 type a linkage error names as missing, or {@code null} when it names none. */
    private static String missingForeignType(LinkageError linkage) {
        if (linkage instanceof NoClassDefFoundError && linkage.getMessage() != null) {
            String missing = linkage.getMessage().replace('/', '.');
            if (missing.startsWith("org.finos.fluxnova.")) {
                return missing;
            }
        }
        return null;
    }

    private static List<ClassLoader> engineClassLoaders() {
        List<ClassLoader> loaders = new ArrayList<>(3);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (configuration != null && configuration.getClassLoader() != null) {
            loaders.add(configuration.getClassLoader());
        }
        ClassLoader context = ClassLoaderUtil.getContextClassloader();
        if (context != null) {
            loaders.add(context);
        }
        ClassLoader engine = ClassLoaderUtil.getClassloader(ReflectUtil.class);
        if (engine != null) {
            loaders.add(engine);
        }
        return loaders;
    }

    /** Whether the object implements any Fluxnova 7 interface or class (an {@code org.finos.fluxnova.} type). */
    static boolean isForeign(Object value) {
        if (value == null) {
            return false;
        }
        for (Class<?> type = value.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().startsWith("org.finos.fluxnova.") || implementsForeign(type.getInterfaces())) {
                return true;
            }
        }
        return false;
    }

    private static boolean implementsForeign(Class<?>[] interfaces) {
        for (Class<?> type : interfaces) {
            if (type.getName().startsWith("org.finos.fluxnova.") || implementsForeign(type.getInterfaces())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The field declarations as a Fluxnova 7 object takes them: an Operaton {@code Expression} value becomes its Fluxnova 7
     * facade (the field or setter is typed with Fluxnova 7's {@code Expression}); other values stay.
     */
    static List<FieldDeclaration> foreignFields(List<FieldDeclaration> fields) {
        if (fields == null) {
            return null;
        }
        List<FieldDeclaration> out = new ArrayList<>(fields.size());
        for (FieldDeclaration field : fields) {
            if (field.getValue() instanceof org.operaton.bpm.engine.delegate.Expression expression) {
                out.add(new FieldDeclaration(
                        field.getName(),
                        org.finos.fluxnova.bpm.engine.delegate.Expression.class.getName(),
                        Bridge.toForeign(expression, org.finos.fluxnova.bpm.engine.delegate.Expression.class)));
            } else {
                out.add(field);
            }
        }
        return out;
    }

    /**
     * Applies the field declarations to a delegate the way Operaton does ({@link ClassDelegateUtil}), converted to
     * Fluxnova 7 expressions when the delegate is a Fluxnova 7 object.
     */
    static void applyFields(List<FieldDeclaration> fields, Object target) {
        ClassDelegateUtil.applyFieldDeclaration(isForeign(target) ? foreignFields(fields) : fields, target);
    }

    /**
     * Converts a Fluxnova 7 callback of {@code kind} to the Operaton callback it stands for; any other value (an Operaton
     * delegate, {@code null}, an object of the wrong type) is returned as it is, for Operaton's own rules to handle.
     */
    static Object toOperaton(Object value, Kind kind) {
        if (value == null || !kind.matches(value.getClass())) {
            return value;
        }
        return switch (kind) {
            case ACTIVITY_BEHAVIOR -> Bridge.toOperaton(value, org.operaton.bpm.engine.delegate.JavaDelegate.class);
            case EXECUTION_LISTENER ->
                value instanceof org.finos.fluxnova.bpm.engine.delegate.ExecutionListener
                        ? Bridge.toOperaton(value, org.operaton.bpm.engine.delegate.ExecutionListener.class)
                        : Bridge.toOperaton(value, org.operaton.bpm.engine.delegate.JavaDelegate.class);
            case TASK_LISTENER -> Bridge.toOperaton(value, org.operaton.bpm.engine.delegate.TaskListener.class);
            case CASE_EXECUTION_LISTENER ->
                Bridge.toOperaton(value, org.operaton.bpm.engine.delegate.CaseExecutionListener.class);
            case CASE_VARIABLE_LISTENER ->
                new CaseVariableListenerAdapter((org.finos.fluxnova.bpm.engine.delegate.CaseVariableListener) value);
            case VARIABLE_MAPPING ->
                new DelegateVariableMappingAdapter(
                        (org.finos.fluxnova.bpm.engine.delegate.DelegateVariableMapping) value);
        };
    }
}
