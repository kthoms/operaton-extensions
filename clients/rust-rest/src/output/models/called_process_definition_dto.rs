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
pub struct CalledProcessDefinitionDto {
    /// The id of the process definition
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The key of the process definition, i.e., the id of the BPMN 2.0 XML process definition.
    #[serde(rename = "key", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub key: Option<Option<String>>,
    /// The category of the process definition.
    #[serde(rename = "category", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub category: Option<Option<String>>,
    /// The description of the process definition.
    #[serde(rename = "description", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub description: Option<Option<String>>,
    /// The name of the process definition.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The version of the process definition that the engine assigned to it.
    #[serde(rename = "version", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub version: Option<Option<i32>>,
    /// The file name of the process definition.
    #[serde(rename = "resource", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resource: Option<Option<String>>,
    /// The deployment id of the process definition.
    #[serde(rename = "deploymentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployment_id: Option<Option<String>>,
    /// The file name of the process definition diagram, if it exists.
    #[serde(rename = "diagram", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub diagram: Option<Option<String>>,
    /// A flag indicating whether the definition is suspended or not.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// The tenant id of the process definition.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The version tag of the process definition.
    #[serde(rename = "versionTag", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub version_tag: Option<Option<String>>,
    /// History time to live value of the process definition. Is used within [History cleanup](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup).
    #[serde(rename = "historyTimeToLive", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub history_time_to_live: Option<Option<i32>>,
    /// A flag indicating whether the process definition is startable in Tasklist or not.
    #[serde(rename = "startableInTasklist", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub startable_in_tasklist: Option<Option<bool>>,
    /// Ids of the CallActivities which call this process.
    #[serde(rename = "calledFromActivityIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub called_from_activity_ids: Option<Option<Vec<String>>>,
    /// The id of the calling process definition
    #[serde(rename = "callingProcessDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub calling_process_definition_id: Option<Option<String>>,
}

impl CalledProcessDefinitionDto {
    pub fn new() -> CalledProcessDefinitionDto {
        CalledProcessDefinitionDto {
            id: None,
            key: None,
            category: None,
            description: None,
            name: None,
            version: None,
            resource: None,
            deployment_id: None,
            diagram: None,
            suspended: None,
            tenant_id: None,
            version_tag: None,
            history_time_to_live: None,
            startable_in_tasklist: None,
            called_from_activity_ids: None,
            calling_process_definition_id: None,
        }
    }
}

