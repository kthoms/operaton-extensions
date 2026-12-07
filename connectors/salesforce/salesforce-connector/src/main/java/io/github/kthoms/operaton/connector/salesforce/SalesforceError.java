/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce;

import java.io.Serializable;
import java.util.List;

/**
 * One entry of the error array the Salesforce REST API answers with, for example {@code
 * [{"message":"...","errorCode":"NOT_FOUND","fields":[]}]}; see
 * <a href="https://developer.salesforce.com/docs/atlas.en-us.api_rest.meta/api_rest/errorcodes.htm">Status
 * Codes and Error Responses</a>.
 *
 * @param errorCode the machine-readable code, for example {@code FIELD_CUSTOM_VALIDATION_EXCEPTION}
 * @param message Salesforce's text; it can quote record data, so it is never part of an exception
 *     message, only available here for code that catches {@link SalesforceApiException}
 * @param fields the API names of the fields concerned, possibly empty
 */
public record SalesforceError(String errorCode, String message, List<String> fields) implements Serializable {

    public SalesforceError {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }

    @Override
    public String toString() {
        return "SalesforceError[" + errorCode + ", fields=" + fields + "]";
    }
}
