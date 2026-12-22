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

/// ExecutionQueryDto : A Execution instance query which defines a list of Execution instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct ExecutionQueryDto {
    /// Filter by the business key of the process instances the executions belong to.
    #[serde(rename = "businessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub business_key: Option<Option<String>>,
    /// Filter by the process definition the executions run on.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Filter by the key of the process definition the executions run on.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Filter by the id of the process instance the execution belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Filter by the id of the activity the execution currently executes.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// Select only those executions that expect a signal of the given name.
    #[serde(rename = "signalEventSubscriptionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub signal_event_subscription_name: Option<Option<String>>,
    /// Select only those executions that expect a message of the given name.
    #[serde(rename = "messageEventSubscriptionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub message_event_subscription_name: Option<Option<String>>,
    /// Only include active executions. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "active", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub active: Option<Option<bool>>,
    /// Only include suspended executions. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// Filter by the incident id.
    #[serde(rename = "incidentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_id: Option<Option<String>>,
    /// Filter by the incident type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    #[serde(rename = "incidentType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_type: Option<Option<String>>,
    /// Filter by the incident message. Exact match.
    #[serde(rename = "incidentMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_message: Option<Option<String>>,
    /// Filter by the incident message that the parameter is a substring of.
    #[serde(rename = "incidentMessageLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_message_like: Option<Option<String>>,
    /// Filter by a  list of tenant ids. An execution must have one of the given tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// An array to only include executions that have variables with certain values.  The array consists of objects with the three properties `name`, `operator` and `value`. `name (String)` is the variable name, `operator (String)` is the comparison operator to be used and `value` the variable value. `value` may be `String`, `Number` or `Boolean`.  Valid operator values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`.
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// An array to only include executions that belong to a process instance with variables with certain values.  The array consists of objects with the three properties `name`, `operator` and `value`. `name (String)` is the variable name, `operator (String)` is the comparison operator to be used and `value` the variable value. `value` may be `String`, `Number` or `Boolean`.  Valid operator values are: `eq` - equal to; `neq` - not equal to.
    #[serde(rename = "processVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_variables: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// Match all variable names provided in `variables` and `processVariables` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    #[serde(rename = "variableNamesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_names_ignore_case: Option<Option<bool>>,
    /// Match all variable values provided in `variables` and `processVariables` case- insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    #[serde(rename = "variableValuesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_values_ignore_case: Option<Option<bool>>,
    /// An array of criteria to sort the result by. Each element of the array is                        an object that specifies one ordering. The position in the array                        identifies the rank of an ordering, i.e., whether it is primary, secondary,                        etc. Has no effect for the `/count` endpoint
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::ExecutionQueryDtoSortingInner>>>,
}

impl ExecutionQueryDto {
    /// A Execution instance query which defines a list of Execution instances
    pub fn new() -> ExecutionQueryDto {
        ExecutionQueryDto {
            business_key: None,
            process_definition_id: None,
            process_definition_key: None,
            process_instance_id: None,
            activity_id: None,
            signal_event_subscription_name: None,
            message_event_subscription_name: None,
            active: None,
            suspended: None,
            incident_id: None,
            incident_type: None,
            incident_message: None,
            incident_message_like: None,
            tenant_id_in: None,
            variables: None,
            process_variables: None,
            variable_names_ignore_case: None,
            variable_values_ignore_case: None,
            sorting: None,
        }
    }
}

