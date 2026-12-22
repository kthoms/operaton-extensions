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
pub struct HistoricActivityInstanceDto {
    /// The id of the activity instance.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the parent activity instance, for example a sub process instance.
    #[serde(rename = "parentActivityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub parent_activity_instance_id: Option<Option<String>>,
    /// The id of the activity that this object is an instance of.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The name of the activity that this object is an instance of.
    #[serde(rename = "activityName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_name: Option<Option<String>>,
    /// The type of the activity that this object is an instance of.
    #[serde(rename = "activityType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_type: Option<Option<String>>,
    /// The key of the process definition that this activity instance belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The id of the process definition that this activity instance belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The id of the process instance that this activity instance belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the execution that executed this activity instance.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The id of the task that is associated to this activity instance. Is only set if the activity is a user task.
    #[serde(rename = "taskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id: Option<Option<String>>,
    /// The assignee of the task that is associated to this activity instance. Is only set if the activity is a user task.
    #[serde(rename = "assignee", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee: Option<Option<String>>,
    /// The id of the called process instance. Is only set if the activity is a call activity and the called instance a process instance.
    #[serde(rename = "calledProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub called_process_instance_id: Option<Option<String>>,
    /// The id of the called case instance. Is only set if the activity is a call activity and the called instance a case instance.
    #[serde(rename = "calledCaseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub called_case_instance_id: Option<Option<String>>,
    /// The time the instance was started. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "startTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub start_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time the instance ended. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "endTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub end_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time the instance took to finish (in milliseconds).
    #[serde(rename = "durationInMillis", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub duration_in_millis: Option<Option<i64>>,
    /// If `true`, this activity instance is canceled.
    #[serde(rename = "canceled", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub canceled: Option<Option<bool>>,
    /// If `true`, this activity instance did complete a BPMN 2.0 scope.
    #[serde(rename = "completeScope", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub complete_scope: Option<Option<bool>>,
    /// The tenant id of the activity instance.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The time after which the activity instance should be removed by the History Cleanup job. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The process instance id of the root process instance that initiated the process containing this activity instance.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
}

impl HistoricActivityInstanceDto {
    pub fn new() -> HistoricActivityInstanceDto {
        HistoricActivityInstanceDto {
            id: None,
            parent_activity_instance_id: None,
            activity_id: None,
            activity_name: None,
            activity_type: None,
            process_definition_key: None,
            process_definition_id: None,
            process_instance_id: None,
            execution_id: None,
            task_id: None,
            assignee: None,
            called_process_instance_id: None,
            called_case_instance_id: None,
            start_time: None,
            end_time: None,
            duration_in_millis: None,
            canceled: None,
            complete_scope: None,
            tenant_id: None,
            removal_time: None,
            root_process_instance_id: None,
        }
    }
}

