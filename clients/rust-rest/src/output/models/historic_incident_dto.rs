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
pub struct HistoricIncidentDto {
    /// The id of the incident.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The key of the process definition this incident is associated with.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The id of the process definition this incident is associated with.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition this incident is associated with.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the execution this incident is associated with.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The process instance id of the root process instance that initiated the process containing this incident.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
    /// The time this incident happened.  [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "createTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub create_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time this incident has been deleted or resolved.  [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "endTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub end_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time after which the incident should be removed by the History Cleanup job. [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The type of incident, for example: `failedJobs` will be returned in case of an incident which identified a failed job during the execution of a process instance. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/incidents/#incident-types) for a list of incident types.
    #[serde(rename = "incidentType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_type: Option<Option<String>>,
    /// The id of the activity this incident is associated with.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The id of the activity on which the last exception occurred.
    #[serde(rename = "failedActivityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub failed_activity_id: Option<Option<String>>,
    /// The id of the associated cause incident which has been triggered.
    #[serde(rename = "causeIncidentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub cause_incident_id: Option<Option<String>>,
    /// The id of the associated root cause incident which has been triggered.
    #[serde(rename = "rootCauseIncidentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_cause_incident_id: Option<Option<String>>,
    /// The payload of this incident.
    #[serde(rename = "configuration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub configuration: Option<Option<String>>,
    /// The payload of this incident at the time when it occurred.
    #[serde(rename = "historyConfiguration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub history_configuration: Option<Option<String>>,
    /// The message of this incident.
    #[serde(rename = "incidentMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_message: Option<Option<String>>,
    /// The id of the tenant this incident is associated with.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The job definition id the incident is associated with.
    #[serde(rename = "jobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_id: Option<Option<String>>,
    /// If true, this incident is open.
    #[serde(rename = "open", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub open: Option<Option<bool>>,
    /// If true, this incident has been deleted.
    #[serde(rename = "deleted", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deleted: Option<Option<bool>>,
    /// If true, this incident has been resolved.
    #[serde(rename = "resolved", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resolved: Option<Option<bool>>,
    /// The annotation set to the incident.
    #[serde(rename = "annotation", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub annotation: Option<Option<String>>,
}

impl HistoricIncidentDto {
    pub fn new() -> HistoricIncidentDto {
        HistoricIncidentDto {
            id: None,
            process_definition_key: None,
            process_definition_id: None,
            process_instance_id: None,
            execution_id: None,
            root_process_instance_id: None,
            create_time: None,
            end_time: None,
            removal_time: None,
            incident_type: None,
            activity_id: None,
            failed_activity_id: None,
            cause_incident_id: None,
            root_cause_incident_id: None,
            configuration: None,
            history_configuration: None,
            incident_message: None,
            tenant_id: None,
            job_definition_id: None,
            open: None,
            deleted: None,
            resolved: None,
            annotation: None,
        }
    }
}

