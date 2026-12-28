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
pub struct ProcessInstanceModificationDto {
    /// Skip execution listener invocation for activities that are started or ended as part of this request.
    #[serde(rename = "skipCustomListeners", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_custom_listeners: Option<Option<bool>>,
    /// Skip execution of [input/output variable mappings](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables#inputoutput-variable-mapping) for activities that are started or ended as part of this request.
    #[serde(rename = "skipIoMappings", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_io_mappings: Option<Option<bool>>,
    /// JSON array of modification instructions. The instructions are executed in the order they are in.
    #[serde(rename = "instructions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub instructions: Option<Option<Vec<models::ProcessInstanceModificationInstructionDto>>>,
    /// An arbitrary text annotation set by a user for auditing reasons.
    #[serde(rename = "annotation", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub annotation: Option<Option<String>>,
}

impl ProcessInstanceModificationDto {
    pub fn new() -> ProcessInstanceModificationDto {
        ProcessInstanceModificationDto {
            skip_custom_listeners: None,
            skip_io_mappings: None,
            instructions: None,
            annotation: None,
        }
    }
}

