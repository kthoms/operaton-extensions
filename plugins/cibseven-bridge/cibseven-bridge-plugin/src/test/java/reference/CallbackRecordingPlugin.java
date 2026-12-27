/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.cibseven.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.cibseven.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.cibseven.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.cibseven.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.cibseven.bpm.engine.impl.cmmn.transformer.AbstractCmmnTransformListener;
import org.cibseven.bpm.engine.impl.cmmn.transformer.CmmnTransformListener;

/**
 * A CIB seven plugin that installs, before and after the engine's own, a no-op {@code AbstractBpmnParseListener} and
 * {@code AbstractCmmnTransformListener} (as an extension that overrides nothing would) and a recording listener of
 * each kind: a proxy of the CIB seven interface that records the name of every callback it receives and does
 * nothing else. Each callback crosses the bridge with all its arguments converted.
 */
public class CallbackRecordingPlugin extends AbstractProcessEnginePlugin {

    private final Set<String> bpmnCallbacks = new TreeSet<>();
    private final Set<String> cmmnCallbacks = new TreeSet<>();
    private final List<String> casePlanModels = new ArrayList<>();

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        BpmnParseListener bpmnRecorder = (BpmnParseListener) Proxy.newProxyInstance(
                BpmnParseListener.class.getClassLoader(),
                new Class<?>[] {BpmnParseListener.class},
                (proxy, method, args) -> record(bpmnCallbacks, method, proxy, args));
        CmmnTransformListener cmmnRecorder = (CmmnTransformListener) Proxy.newProxyInstance(
                CmmnTransformListener.class.getClassLoader(),
                new Class<?>[] {CmmnTransformListener.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("transformCasePlanModel")
                            && args[0] instanceof org.cibseven.bpm.model.cmmn.instance.CasePlanModel model) {
                        synchronized (casePlanModels) {
                            casePlanModels.add(model.getName() + " id=" + model.getId() + " in "
                                    + ((org.cibseven.bpm.model.cmmn.instance.Case) model.getParentElement()).getId());
                        }
                    }
                    return record(cmmnCallbacks, method, proxy, args);
                });
        List<BpmnParseListener> preBpmn = configuration.getCustomPreBPMNParseListeners();
        if (preBpmn == null) {
            preBpmn = new ArrayList<>();
            configuration.setCustomPreBPMNParseListeners(preBpmn);
        }
        preBpmn.add(new AbstractBpmnParseListener() {});
        preBpmn.add(bpmnRecorder);
        List<BpmnParseListener> postBpmn = configuration.getCustomPostBPMNParseListeners();
        if (postBpmn == null) {
            postBpmn = new ArrayList<>();
            configuration.setCustomPostBPMNParseListeners(postBpmn);
        }
        postBpmn.add(new AbstractBpmnParseListener() {});
        List<CmmnTransformListener> preCmmn = configuration.getCustomPreCmmnTransformListeners();
        if (preCmmn == null) {
            preCmmn = new ArrayList<>();
            configuration.setCustomPreCmmnTransformListeners(preCmmn);
        }
        preCmmn.add(new AbstractCmmnTransformListener() {});
        preCmmn.add(cmmnRecorder);
        List<CmmnTransformListener> postCmmn = configuration.getCustomPostCmmnTransformListeners();
        if (postCmmn == null) {
            postCmmn = new ArrayList<>();
            configuration.setCustomPostCmmnTransformListeners(postCmmn);
        }
        postCmmn.add(new AbstractCmmnTransformListener() {});
    }

    private static Object record(Set<String> callbacks, java.lang.reflect.Method method, Object proxy, Object[] args) {
        switch (method.getName()) {
            case "equals":
                return proxy == args[0];
            case "hashCode":
                return System.identityHashCode(proxy);
            case "toString":
                return "recording " + method.getDeclaringClass().getSimpleName();
            default:
                synchronized (callbacks) {
                    callbacks.add(method.getName());
                }
                return null;
        }
    }

    /** The names of the BPMN parse callbacks received so far. */
    public Set<String> bpmnCallbacks() {
        synchronized (bpmnCallbacks) {
            return new TreeSet<>(bpmnCallbacks);
        }
    }

    /** Each CIB seven case plan model a transform callback received: its name, its id and its case's id. */
    public List<String> casePlanModels() {
        synchronized (casePlanModels) {
            return List.copyOf(casePlanModels);
        }
    }

    /** The names of the CMMN transform callbacks received so far. */
    public Set<String> cmmnCallbacks() {
        synchronized (cmmnCallbacks) {
            return new TreeSet<>(cmmnCallbacks);
        }
    }
}
