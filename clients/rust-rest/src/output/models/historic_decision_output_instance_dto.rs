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
pub struct HistoricDecisionOutputInstanceDto {
    /// The id of the decision output value.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the decision instance the output value belongs to.
    #[serde(rename = "decisionInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_instance_id: Option<Option<String>>,
    /// The id of the clause the output value belongs to.
    #[serde(rename = "clauseId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub clause_id: Option<Option<String>>,
    /// The name of the clause the output value belongs to.
    #[serde(rename = "clauseName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub clause_name: Option<Option<String>>,
    /// The id of the rule the output value belongs to.
    #[serde(rename = "ruleId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub rule_id: Option<Option<String>>,
    /// The order of the rule the output value belongs to.
    #[serde(rename = "ruleOrder", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub rule_order: Option<Option<i32>>,
    /// An error message in case a Java Serialized Object could not be de-serialized.
    #[serde(rename = "errorMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_message: Option<Option<String>>,
    /// The name of the output variable.
    #[serde(rename = "variableName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_name: Option<Option<String>>,
    /// The value type of the variable.
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<String>>,
    /// The time the variable was inserted.  [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "createTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub create_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time after which the entry should be removed by the History Cleanup job. [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The process instance id of the root process instance that initiated the process containing this entry.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
    /// The variable's value. Value differs depending on the variable's type and on the `disableCustomObjectDeserialization` parameter.
    #[serde(rename = "value", skip_serializing_if = "Option::is_none")]
    pub value: Option<serde_json::Value>,
    /// A JSON object containing additional, value-type-dependent properties.  For variables of type `Object`, the following properties are returned:  * `objectTypeName`: A string representation of the object's type name.  * `serializationDataFormat`: The serialization format used to store the variable.
    #[serde(rename = "valueInfo", skip_serializing_if = "Option::is_none")]
    pub value_info: Option<std::collections::HashMap<String, serde_json::Value>>,
}

impl HistoricDecisionOutputInstanceDto {
    pub fn new() -> HistoricDecisionOutputInstanceDto {
        HistoricDecisionOutputInstanceDto {
            id: None,
            decision_instance_id: None,
            clause_id: None,
            clause_name: None,
            rule_id: None,
            rule_order: None,
            error_message: None,
            variable_name: None,
            r#type: None,
            create_time: None,
            removal_time: None,
            root_process_instance_id: None,
            value: None,
            value_info: None,
        }
    }
}

