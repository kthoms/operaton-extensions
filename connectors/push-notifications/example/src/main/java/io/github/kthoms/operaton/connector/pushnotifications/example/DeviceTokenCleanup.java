/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import java.util.List;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.stereotype.Component;

/** Removes the tokens the push provider reported as invalid ({@code pushInvalidTokens}) from the device register. */
@Component("deviceTokenCleanup")
public class DeviceTokenCleanup implements JavaDelegate {

    private final DeviceTokens deviceTokens;

    public DeviceTokenCleanup(DeviceTokens deviceTokens) {
        this.deviceTokens = deviceTokens;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void execute(DelegateExecution execution) {
        List<String> invalid = (List<String>) execution.getVariable("pushInvalidTokens");
        deviceTokens.remove((String) execution.getVariable("customerId"), invalid);
    }
}
