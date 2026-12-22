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
pub struct DeleteProcessInstancesDto {
    /// A list process instance ids to delete.
    #[serde(rename = "processInstanceIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_ids: Option<Option<Vec<String>>>,
    /// A string with delete reason.
    #[serde(rename = "deleteReason", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub delete_reason: Option<Option<String>>,
    /// Skip execution listener invocation for activities that are started or ended as part of this request.
    #[serde(rename = "skipCustomListeners", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_custom_listeners: Option<Option<bool>>,
    /// Skip deletion of the subprocesses related to deleted processes as part of this request.
    #[serde(rename = "skipSubprocesses", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_subprocesses: Option<Option<bool>>,
    /// Skip execution of [input/output variable mappings](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables#inputoutput-variable-mapping) for activities that are started or ended as part of this request.
    #[serde(rename = "skipIoMappings", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub skip_io_mappings: Option<Option<bool>>,
    #[serde(rename = "processInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub process_instance_query: Option<Box<models::ProcessInstanceQueryDto>>,
    #[serde(rename = "historicProcessInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub historic_process_instance_query: Option<Box<models::HistoricProcessInstanceQueryDto>>,
}

impl DeleteProcessInstancesDto {
    pub fn new() -> DeleteProcessInstancesDto {
        DeleteProcessInstancesDto {
            process_instance_ids: None,
            delete_reason: None,
            skip_custom_listeners: None,
            skip_subprocesses: None,
            skip_io_mappings: None,
            process_instance_query: None,
            historic_process_instance_query: None,
        }
    }
}

