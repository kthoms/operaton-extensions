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
pub struct RestartProcessInstanceDto {
    /// A list of process instance ids to restart.
    #[serde(rename = "processInstanceIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_ids: Option<Option<Vec<String>>>,
    #[serde(rename = "historicProcessInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub historic_process_instance_query: Option<Box<models::HistoricProcessInstanceQueryDto>>,
    /// Skip execution listener invocation for activities that are started as part of this request.
    #[serde(rename = "skipCustomListeners", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_custom_listeners: Option<Option<bool>>,
    /// Skip execution of [input/output variable mappings](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables#inputoutput-variable-mapping) for activities that are started as part of this request.
    #[serde(rename = "skipIoMappings", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_io_mappings: Option<Option<bool>>,
    /// Set the initial set of variables during restart. By default, the last set of variables is used.
    #[serde(rename = "initialVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub initial_variables: Option<Option<bool>>,
    /// Do not take over the business key of the historic process instance.
    #[serde(rename = "withoutBusinessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_business_key: Option<Option<bool>>,
    /// **Optional**. A JSON array of instructions that specify which activities to start the process instance at. If this property is omitted, the process instance starts at its default blank start event.
    #[serde(rename = "instructions", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub instructions: Option<Option<Vec<models::RestartProcessInstanceModificationInstructionDto>>>,
}

impl RestartProcessInstanceDto {
    pub fn new() -> RestartProcessInstanceDto {
        RestartProcessInstanceDto {
            process_instance_ids: None,
            historic_process_instance_query: None,
            skip_custom_listeners: None,
            skip_io_mappings: None,
            initial_variables: None,
            without_business_key: None,
            instructions: None,
        }
    }
}

