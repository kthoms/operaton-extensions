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

/// HistoricActivityInstanceQueryDto : A historic activity instance query which defines a group of historic activity instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct HistoricActivityInstanceQueryDto {
    /// Filter by activity instance id.
    #[serde(rename = "activityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id: Option<Option<String>>,
    /// Filter by process instance id.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Filter by process definition id.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Filter by the id of the execution that executed the activity instance.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// Filter by the activity id (according to BPMN 2.0 XML).
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// Filter by the activity name (according to BPMN 2.0 XML).
    #[serde(rename = "activityName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_name: Option<Option<String>>,
    /// Filter by activity type.
    #[serde(rename = "activityType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_type: Option<Option<String>>,
    /// Only include activity instances that are user tasks and assigned to a given user.
    #[serde(rename = "taskAssignee", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_assignee: Option<Option<String>>,
    /// Only include finished activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    #[serde(rename = "finished", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub finished: Option<Option<bool>>,
    /// Only include unfinished activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    #[serde(rename = "unfinished", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub unfinished: Option<Option<bool>>,
    /// Only include canceled activity instances. Value may only be `true`, as `false` behaves the same as when the property is not set.
    #[serde(rename = "canceled", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub canceled: Option<Option<bool>>,
    /// Only include activity instances which completed a scope. Value may only be `true`, as `false` behaves the same as when the property is not set.
    #[serde(rename = "completeScope", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub complete_scope: Option<Option<bool>>,
    /// Restrict to instances that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "startedBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub started_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to instances that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "startedAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub started_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to instances that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "finishedBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub finished_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to instances that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "finishedAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub finished_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Must be a JSON array of Strings. An activity instance must have one of the given tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include historic activity instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Apply sorting of the result
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::HistoricActivityInstanceQueryDtoSortingInner>>>,
}

impl HistoricActivityInstanceQueryDto {
    /// A historic activity instance query which defines a group of historic activity instances
    pub fn new() -> HistoricActivityInstanceQueryDto {
        HistoricActivityInstanceQueryDto {
            activity_instance_id: None,
            process_instance_id: None,
            process_definition_id: None,
            execution_id: None,
            activity_id: None,
            activity_name: None,
            activity_type: None,
            task_assignee: None,
            finished: None,
            unfinished: None,
            canceled: None,
            complete_scope: None,
            started_before: None,
            started_after: None,
            finished_before: None,
            finished_after: None,
            tenant_id_in: None,
            without_tenant_id: None,
            sorting: None,
        }
    }
}

