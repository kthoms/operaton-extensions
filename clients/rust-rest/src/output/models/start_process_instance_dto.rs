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
pub struct StartProcessInstanceDto {
    /// The business key of the process instance.
    #[serde(rename = "businessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub business_key: Option<Option<String>>,
    /// 
    #[serde(rename = "variables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Option<std::collections::HashMap<String, models::VariableValueDto>>>,
    /// The case instance id the process instance is to be initialized with. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// **Optional**. A JSON array of instructions that specify which activities to start the process instance at. If this property is omitted, the process instance starts at its default blank start event.
    #[serde(rename = "startInstructions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub start_instructions: Option<Option<Vec<models::ProcessInstanceModificationInstructionDto>>>,
    /// Skip execution listener invocation for activities that are started or ended as part of this request. **Note**: This option is currently only respected when start instructions are submitted via the `startInstructions` property.
    #[serde(rename = "skipCustomListeners", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_custom_listeners: Option<Option<bool>>,
    /// Skip execution of [input/output variable mappings](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables#inputoutput-variable-mapping) for activities that are started or ended as part of this request. **Note**: This option is currently only respected when start instructions are submitted via the `startInstructions` property.
    #[serde(rename = "skipIoMappings", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_io_mappings: Option<Option<bool>>,
    /// Indicates if the variables, which was used by the process instance during execution, should be returned. Default value: `false`
    #[serde(rename = "withVariablesInReturn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_variables_in_return: Option<Option<bool>>,
}

impl StartProcessInstanceDto {
    pub fn new() -> StartProcessInstanceDto {
        StartProcessInstanceDto {
            business_key: None,
            variables: None,
            case_instance_id: None,
            start_instructions: None,
            skip_custom_listeners: None,
            skip_io_mappings: None,
            with_variables_in_return: None,
        }
    }
}

