/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.example;

import org.finos.fluxnova.bpm.engine.delegate.DelegateExecution;
import org.finos.fluxnova.bpm.engine.delegate.JavaDelegate;
import org.finos.fluxnova.spin.Spin;
import org.finos.fluxnova.spin.json.SpinJsonNode;

/**
 * Registers a Fluxnova Spin {@code json} value as a process variable and reads it back through the facade,
 * exercising the data format SPI (Review Focus 6): {@code document} crosses to Operaton as its own {@code json}
 * Spin value (converted by the bridge's {@code SpinConversions}, backed by Operaton's own
 * {@code operaton-spin-dataformat-json-jackson}), and reading it back here proves the round trip, independent of
 * the excepted {@code fluxnova-engine-plugin-spin} (that exception is about Fluxnova's own Spin *plugin*, not the
 * generic Spin value conversion the bridge itself performs).
 */
public class JsonRoundTripDelegate implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        String name = (String) execution.getVariable("name");
        SpinJsonNode document = Spin.JSON("{\"name\":\"" + name + "\"}");
        execution.setVariable("document", document);

        SpinJsonNode reread = (SpinJsonNode) execution.getVariable("document");
        execution.setVariable("documentName", reread.prop("name").stringValue());
    }
}
