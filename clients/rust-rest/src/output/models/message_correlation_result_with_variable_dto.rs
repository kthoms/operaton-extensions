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

/// MessageCorrelationResultWithVariableDto : The `processInstance` property only has a value if the resultType is set to `ProcessDefinition`. The processInstance with the properties as described in the [get single instance](#tag/Process-Instance/operation/getProcessInstance) method.  The `execution` property only has a value if the resultType is set to `Execution`. The execution with the properties as described in the [get single execution](#tag/Execution/operation/getExecution) method.
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct MessageCorrelationResultWithVariableDto {
    /// Indicates if the message was correlated to a message start event or an  intermediate message catching event. In the first case, the resultType is  `ProcessDefinition` and otherwise `Execution`.
    #[serde(rename = "resultType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub result_type: Option<Option<ResultType>>,
    #[serde(rename = "processInstance", skip_serializing_if = "Option::is_none")]
    pub process_instance: Option<Box<models::ProcessInstanceDto>>,
    #[serde(rename = "execution", skip_serializing_if = "Option::is_none")]
    pub execution: Option<Box<models::ExecutionDto>>,
    /// This property is returned if the `variablesInResultEnabled` is set to `true`. Contains a list of the process variables. 
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
}

impl MessageCorrelationResultWithVariableDto {
    /// The `processInstance` property only has a value if the resultType is set to `ProcessDefinition`. The processInstance with the properties as described in the [get single instance](#tag/Process-Instance/operation/getProcessInstance) method.  The `execution` property only has a value if the resultType is set to `Execution`. The execution with the properties as described in the [get single execution](#tag/Execution/operation/getExecution) method.
    pub fn new() -> MessageCorrelationResultWithVariableDto {
        MessageCorrelationResultWithVariableDto {
            result_type: None,
            process_instance: None,
            execution: None,
            variables: None,
        }
    }
}
/// Indicates if the message was correlated to a message start event or an  intermediate message catching event. In the first case, the resultType is  `ProcessDefinition` and otherwise `Execution`.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum ResultType {
    #[serde(rename = "Execution")]
    Execution,
    #[serde(rename = "ProcessDefinition")]
    ProcessDefinition,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for ResultType {
    fn default() -> ResultType {
        Self::Execution
    }
}

