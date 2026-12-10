/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow;

import java.io.Serializable;

/**
 * The {@code error} object of a ServiceNow REST error answer, {@code
 * {"error":{"message":"No Record found","detail":"Record doesn't exist or ACL restricts the record
 * retrieval"},"status":"failure"}}; see the Table API reference of ServiceNow.
 *
 * @param message ServiceNow's text; it can quote record data, so it is never part of an exception
 *     message, only available here for code that catches {@link ServiceNowApiException}; may be
 *     {@code null}
 * @param detail ServiceNow's detail text, with the same restriction; may be {@code null}
 */
public record ServiceNowError(String message, String detail) implements Serializable {

    @Override
    public String toString() {
        return "ServiceNowError[message and detail hidden]";
    }
}
