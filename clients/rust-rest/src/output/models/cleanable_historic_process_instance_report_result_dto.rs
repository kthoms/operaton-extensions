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
pub struct CleanableHistoricProcessInstanceReportResultDto {
    /// The id of the process definition.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The name of the process definition.
    #[serde(rename = "processDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_name: Option<Option<String>>,
    /// The version of the process definition.
    #[serde(rename = "processDefinitionVersion", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_version: Option<Option<i32>>,
    /// The history time to live of the process definition.
    #[serde(rename = "historyTimeToLive", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub history_time_to_live: Option<Option<i32>>,
    /// The count of the finished historic process instances.
    #[serde(rename = "finishedProcessInstanceCount", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub finished_process_instance_count: Option<Option<i64>>,
    /// The count of the cleanable historic process instances, referring to history time to live.
    #[serde(rename = "cleanableProcessInstanceCount", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub cleanable_process_instance_count: Option<Option<i64>>,
    /// The tenant id of the process definition.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
}

impl CleanableHistoricProcessInstanceReportResultDto {
    pub fn new() -> CleanableHistoricProcessInstanceReportResultDto {
        CleanableHistoricProcessInstanceReportResultDto {
            process_definition_id: None,
            process_definition_key: None,
            process_definition_name: None,
            process_definition_version: None,
            history_time_to_live: None,
            finished_process_instance_count: None,
            cleanable_process_instance_count: None,
            tenant_id: None,
        }
    }
}

