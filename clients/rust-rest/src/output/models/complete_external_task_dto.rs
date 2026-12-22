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
pub struct CompleteExternalTaskDto {
    /// **Mandatory.** The ID of the worker who is performing the operation on the external task. If the task is already locked, must match the id of the worker who has most recently locked the task.
    #[serde(rename = "workerId", skip_serializing_if = "Option::is_none")]
    pub worker_id: Option<String>,
    /// A JSON object containing variable key-value pairs. Each key is a variable name and each value a JSON variable value object with the following properties:
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// A JSON object containing local variable key-value pairs. Local variables are set only in the scope of external task. Each key is a variable name and each value a JSON variable value object with the following properties:
    #[serde(rename = "localVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub local_variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
}

impl CompleteExternalTaskDto {
    pub fn new() -> CompleteExternalTaskDto {
        CompleteExternalTaskDto {
            worker_id: None,
            variables: None,
            local_variables: None,
        }
    }
}

