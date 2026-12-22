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
pub struct CompleteTaskDto {
    /// A JSON object containing variable key-value pairs.
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// Indicates whether the response should contain the process variables or not. The default is `false` with a response code of `204`. If set to `true` the response contains the process variables and has a response code of `200`. If the task is not associated with a process instance (e.g. if it's part of a case instance) no variables will be returned.
    #[serde(rename = "withVariablesInReturn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_variables_in_return: Option<Option<bool>>,
}

impl CompleteTaskDto {
    pub fn new() -> CompleteTaskDto {
        CompleteTaskDto {
            variables: None,
            with_variables_in_return: None,
        }
    }
}

