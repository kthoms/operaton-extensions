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
pub struct HistoricIdentityLinkLogDto {
    /// Id of the Historic identity link entry.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The time when the identity link is logged.  [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "time", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The type of identity link (candidate/assignee/owner).
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<String>>,
    /// The id of the user/assignee.
    #[serde(rename = "userId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub user_id: Option<Option<String>>,
    /// The id of the group.
    #[serde(rename = "groupId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub group_id: Option<Option<String>>,
    /// The id of the task.
    #[serde(rename = "taskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id: Option<Option<String>>,
    /// The id of the process definition.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Type of operation (add/delete).
    #[serde(rename = "operationType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub operation_type: Option<Option<String>>,
    /// The id of the assigner.
    #[serde(rename = "assignerId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assigner_id: Option<Option<String>>,
    /// The id of the tenant.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The time after which the identity link should be removed by the History Cleanup job.  [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The process instance id of the root process instance that initiated the process containing this identity link.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
}

impl HistoricIdentityLinkLogDto {
    pub fn new() -> HistoricIdentityLinkLogDto {
        HistoricIdentityLinkLogDto {
            id: None,
            time: None,
            r#type: None,
            user_id: None,
            group_id: None,
            task_id: None,
            process_definition_id: None,
            process_definition_key: None,
            operation_type: None,
            assigner_id: None,
            tenant_id: None,
            removal_time: None,
            root_process_instance_id: None,
        }
    }
}

