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
pub struct ExternalTaskBpmnError {
    /// An error code that indicates the predefined error. It is used to identify the BPMN error handler.
    #[serde(rename = "errorCode", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_code: Option<Option<String>>,
    /// An error message that describes the error.
    #[serde(rename = "errorMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_message: Option<Option<String>>,
    /// A JSON object containing variable key-value pairs.
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// The id of the worker that reports the failure. Must match the id of the worker who has most recently locked the task.
    #[serde(rename = "workerId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub worker_id: Option<Option<String>>,
}

impl ExternalTaskBpmnError {
    pub fn new() -> ExternalTaskBpmnError {
        ExternalTaskBpmnError {
            error_code: None,
            error_message: None,
            variables: None,
            worker_id: None,
        }
    }
}

