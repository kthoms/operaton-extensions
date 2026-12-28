// Copyright 2026 the Operaton Extensions contributors
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

use crate::models;
use serde::{Deserialize, Serialize};

#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct CorrelationMessageDto {
    /// The name of the message to deliver.
    #[serde(rename = "messageName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub message_name: Option<Option<String>>,
    /// Used for correlation of process instances that wait for incoming messages. Will only correlate to executions that belong to a process instance with the provided business key.
    #[serde(rename = "businessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub business_key: Option<Option<String>>,
    /// Used to correlate the message for a tenant with the given id. Will only correlate to executions and process definitions which belong to the tenant. Must not be supplied in conjunction with a `withoutTenantId`.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// A Boolean value that indicates whether the message should only be correlated to executions and process definitions which belong to no tenant or not. Value may only be `true`, as `false` is the default behavior. Must not be supplied in conjunction with a `tenantId`.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Used to correlate the message to the process instance with the given id.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Used for correlation of process instances that wait for incoming messages. Has to be a JSON object containing key-value pairs that are matched against process instance variables during correlation. Each key is a variable name and each value a JSON variable value object with the following properties.
    #[serde(rename = "correlationKeys", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub correlation_keys: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// Local variables used for correlation of executions (process instances) that wait for incoming messages. Has to be a JSON object containing key-value pairs that are matched against local variables during correlation. Each key is a variable name and each value a JSON variable value object with the following properties.
    #[serde(rename = "localCorrelationKeys", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub local_correlation_keys: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// A map of variables that is injected into the triggered execution or process instance after the message has been delivered. Each key is a variable name and each value a JSON variable value object with the following properties.
    #[serde(rename = "processVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// A map of local variables that is injected into the execution waiting on the message. Each key is a variable name and each value a JSON variable value object with the following properties.
    #[serde(rename = "processVariablesLocal", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_variables_local: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// A map of variables that is injected into the new scope triggered by message correlation. Each key is a variable name and each value a JSON variable value object with the following properties.
    #[serde(rename = "processVariablesToTriggeredScope", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_variables_to_triggered_scope: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// A Boolean value that indicates whether the message should be correlated to exactly one entity or multiple entities. If the value is set to `false`, the message will be correlated to exactly one entity (execution or process definition). If the value is set to `true`, the message will be correlated to multiple executions and a process definition that can be instantiated by this message in one go.
    #[serde(rename = "all", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub all: Option<Option<bool>>,
    /// A Boolean value that indicates whether the result of the correlation should be returned or not. If this property is set to `true`, there will be returned a list of message correlation result objects. Depending on the all property, there will be either one ore more returned results in the list.  The default value is `false`, which means no result will be returned.
    #[serde(rename = "resultEnabled", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub result_enabled: Option<Option<bool>>,
    /// A Boolean value that indicates whether the result of the correlation should contain process variables or not. The parameter resultEnabled should be set to `true` in order to use this it.  The default value is `false`, which means the variables will not be returned.
    #[serde(rename = "variablesInResultEnabled", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables_in_result_enabled: Option<Option<bool>>,
}

impl CorrelationMessageDto {
    pub fn new() -> CorrelationMessageDto {
        CorrelationMessageDto {
            message_name: None,
            business_key: None,
            tenant_id: None,
            without_tenant_id: None,
            process_instance_id: None,
            correlation_keys: None,
            local_correlation_keys: None,
            process_variables: None,
            process_variables_local: None,
            process_variables_to_triggered_scope: None,
            all: None,
            result_enabled: None,
            variables_in_result_enabled: None,
        }
    }
}

