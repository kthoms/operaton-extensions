// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.impl.task.bridge;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.ConvertingList;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.ConvertingMap;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.finos.fluxnova.bpm.engine.delegate.TaskListener;
import org.finos.fluxnova.bpm.engine.impl.task.TaskDefinition;

/**
 * The Fluxnova 7 view of an Operaton task definition, as a parse or transform listener reaches it through a user or
 * human task's behaviour: its task listeners, added (a Fluxnova 7 listener is reverse-adapted), read as a live view of
 * the Operaton map (each event's list a live view too) and replaced. Every other member is inherited and throws
 * {@code NotImplemented}.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class TaskDefinitionFacade extends TaskDefinition
        implements Adapter<org.operaton.bpm.engine.impl.task.TaskDefinition> {

    private final org.operaton.bpm.engine.impl.task.TaskDefinition delegate;

    public TaskDefinitionFacade(org.operaton.bpm.engine.impl.task.TaskDefinition delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.task.TaskDefinition unwrap() {
        return delegate;
    }

    @Override
    public void addTaskListener(String eventName, TaskListener taskListener) {
        try {
            delegate.addTaskListener(
                    eventName, Bridge.toOperaton(taskListener, org.operaton.bpm.engine.delegate.TaskListener.class));
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public Map<String, List<TaskListener>> getTaskListeners() {
        try {
            Map<String, List<org.operaton.bpm.engine.delegate.TaskListener>> listeners = delegate.getTaskListeners();
            return listeners == null
                    ? null
                    : new ConvertingMap<>(
                            listeners, TaskDefinitionFacade::foreignList, TaskDefinitionFacade::operatonList);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    @Override
    public void setTaskListeners(Map<String, List<TaskListener>> taskListeners) {
        try {
            if (taskListeners == null) {
                delegate.setTaskListeners(null);
                return;
            }
            Map<String, List<org.operaton.bpm.engine.delegate.TaskListener>> operaton = new LinkedHashMap<>();
            for (Map.Entry<String, List<TaskListener>> entry : taskListeners.entrySet()) {
                operaton.put(entry.getKey(), entry.getValue() == null ? null : operatonList(entry.getValue()));
            }
            delegate.setTaskListeners(operaton);
        } catch (RuntimeException bridgeError) {
            throw Exceptions.toForeign(bridgeError);
        }
    }

    /** A live view of an event's Operaton listener list. */
    private static List<TaskListener> foreignList(List<org.operaton.bpm.engine.delegate.TaskListener> operaton) {
        return new ConvertingList<>(
                operaton,
                listener -> Bridge.toForeign(listener, TaskListener.class),
                listener -> Bridge.toOperaton(listener, org.operaton.bpm.engine.delegate.TaskListener.class));
    }

    /**
     * The Operaton list behind a view, or a new Operaton list with the listeners of a Fluxnova 7 list (each one
     * reverse-adapted, a facade unwrapped to its Operaton listener).
     */
    private static List<org.operaton.bpm.engine.delegate.TaskListener> operatonList(List<TaskListener> foreign) {
        if (foreign instanceof ConvertingList<?, ?> view) {
            return (List<org.operaton.bpm.engine.delegate.TaskListener>) view.backing();
        }
        List<org.operaton.bpm.engine.delegate.TaskListener> operaton = new ArrayList<>(foreign.size());
        for (TaskListener listener : foreign) {
            operaton.add(Bridge.toOperaton(listener, org.operaton.bpm.engine.delegate.TaskListener.class));
        }
        return operaton;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> adapter && delegate.equals(adapter.unwrap());
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }

    @Override
    public String toString() {
        return delegate.toString();
    }
}
