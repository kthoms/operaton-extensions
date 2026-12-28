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
pub struct ExternalTaskFailureDto {
    /// **Mandatory.** The ID of the worker who is performing the operation on the external task. If the task is already locked, must match the id of the worker who has most recently locked the task.
    #[serde(rename = "workerId", skip_serializing_if = "Option::is_none")]
    pub worker_id: Option<String>,
    /// An message indicating the reason of the failure.
    #[serde(rename = "errorMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_message: Option<Option<String>>,
    /// A detailed error description.
    #[serde(rename = "errorDetails", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_details: Option<Option<String>>,
    /// A number of how often the task should be retried. Must be >= 0. If this is 0, an incident is created and the task cannot be fetched anymore unless the retries are increased again. The incident's message is set to the `errorMessage` parameter.
    #[serde(rename = "retries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub retries: Option<Option<i32>>,
    /// A timeout in milliseconds before the external task becomes available again for fetching. Must be >= 0.
    #[serde(rename = "retryTimeout", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub retry_timeout: Option<Option<i64>>,
    /// A JSON object containing variable key-value pairs. Each key is a variable name and each value a JSON variable value object with the following properties:
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// A JSON object containing local variable key-value pairs. Local variables are set only in the scope of external task. Each key is a variable name and each value a JSON variable value object with the following properties:
    #[serde(rename = "localVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub local_variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
}

impl ExternalTaskFailureDto {
    pub fn new() -> ExternalTaskFailureDto {
        ExternalTaskFailureDto {
            worker_id: None,
            error_message: None,
            error_details: None,
            retries: None,
            retry_timeout: None,
            variables: None,
            local_variables: None,
        }
    }
}

