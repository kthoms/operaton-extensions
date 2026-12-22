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
pub struct HistoricProcessInstanceDto {
    /// The id of the process instance.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The process instance id of the root process instance that initiated the process.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
    /// The id of the parent process instance, if it exists.
    #[serde(rename = "superProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub super_process_instance_id: Option<Option<String>>,
    /// The id of the parent case instance, if it exists.
    #[serde(rename = "superCaseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub super_case_instance_id: Option<Option<String>>,
    /// The id of the parent case instance, if it exists. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// The name of the process definition that this process instance belongs to.
    #[serde(rename = "processDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_name: Option<Option<String>>,
    /// The key of the process definition that this process instance belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The version of the process definition that this process instance belongs to.
    #[serde(rename = "processDefinitionVersion", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_version: Option<Option<i32>>,
    /// The id of the process definition that this process instance belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The business key of the process instance.
    #[serde(rename = "businessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub business_key: Option<Option<String>>,
    /// The time the instance was started. Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "startTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub start_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time the instance ended. Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "endTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub end_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time after which the instance should be removed by the History Cleanup job. Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time the instance took to finish (in milliseconds).
    #[serde(rename = "durationInMillis", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub duration_in_millis: Option<Option<i64>>,
    /// The id of the user who started the process instance.
    #[serde(rename = "startUserId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub start_user_id: Option<Option<String>>,
    /// The id of the initial activity that was executed (e.g., a start event).
    #[serde(rename = "startActivityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub start_activity_id: Option<Option<String>>,
    /// The provided delete reason in case the process instance was canceled during execution.
    #[serde(rename = "deleteReason", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub delete_reason: Option<Option<String>>,
    /// The tenant id of the process instance.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// Last state of the process instance, possible values are:  `ACTIVE` - running process instance  `SUSPENDED` - suspended process instances  `COMPLETED` - completed through normal end event  `EXTERNALLY_TERMINATED` - terminated externally, for instance through REST API  `INTERNALLY_TERMINATED` - terminated internally, for instance by terminating boundary event
    #[serde(rename = "state", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub state: Option<Option<State>>,
    /// The id of the original process instance which was restarted.
    #[serde(rename = "restartedProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub restarted_process_instance_id: Option<Option<String>>,
}

impl HistoricProcessInstanceDto {
    pub fn new() -> HistoricProcessInstanceDto {
        HistoricProcessInstanceDto {
            id: None,
            root_process_instance_id: None,
            super_process_instance_id: None,
            super_case_instance_id: None,
            case_instance_id: None,
            process_definition_name: None,
            process_definition_key: None,
            process_definition_version: None,
            process_definition_id: None,
            business_key: None,
            start_time: None,
            end_time: None,
            removal_time: None,
            duration_in_millis: None,
            start_user_id: None,
            start_activity_id: None,
            delete_reason: None,
            tenant_id: None,
            state: None,
            restarted_process_instance_id: None,
        }
    }
}
/// Last state of the process instance, possible values are:  `ACTIVE` - running process instance  `SUSPENDED` - suspended process instances  `COMPLETED` - completed through normal end event  `EXTERNALLY_TERMINATED` - terminated externally, for instance through REST API  `INTERNALLY_TERMINATED` - terminated internally, for instance by terminating boundary event
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum State {
    #[serde(rename = "ACTIVE")]
    Active,
    #[serde(rename = "SUSPENDED")]
    Suspended,
    #[serde(rename = "COMPLETED")]
    Completed,
    #[serde(rename = "EXTERNALLY_TERMINATED")]
    ExternallyTerminated,
    #[serde(rename = "INTERNALLY_TERMINATED")]
    InternallyTerminated,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for State {
    fn default() -> State {
        Self::Active
    }
}

