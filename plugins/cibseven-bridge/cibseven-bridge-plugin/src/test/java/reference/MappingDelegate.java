/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package reference;

import org.cibseven.bpm.engine.delegate.DelegateExecution;
import org.cibseven.bpm.engine.delegate.DelegateVariableMapping;
import org.cibseven.bpm.engine.delegate.VariableScope;
import org.cibseven.bpm.engine.variable.VariableMap;

/** Passes {@code name} into the called process as {@code inName}, and back out as {@code outName} with a "!". */
public class MappingDelegate implements DelegateVariableMapping {

    @Override
    public void mapInputVariables(DelegateExecution superExecution, VariableMap subVariables) {
        subVariables.put("inName", superExecution.getVariable("name"));
    }

    @Override
    public void mapOutputVariables(DelegateExecution superExecution, VariableScope subInstance) {
        superExecution.setVariable("outName", subInstance.getVariable("inName") + "!");
    }
}
