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

/// TransitionInstanceDto : A JSON object corresponding to the Activity Instance tree of the given process instance.
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct TransitionInstanceDto {
    /// The id of the transition instance.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the parent activity instance, for example a sub process instance.
    #[serde(rename = "parentActivityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub parent_activity_instance_id: Option<Option<String>>,
    /// The id of the activity that this instance enters (asyncBefore job) or leaves (asyncAfter job)
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The name of the activity that this instance enters (asyncBefore job) or leaves (asyncAfter job)
    #[serde(rename = "activityName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_name: Option<Option<String>>,
    /// The type of the activity that this instance enters (asyncBefore job) or leaves (asyncAfter job)
    #[serde(rename = "activityType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_type: Option<Option<String>>,
    /// The id of the process instance this instance is part of.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the process definition.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The execution id.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// A list of incident ids.
    #[serde(rename = "incidentIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_ids: Option<Option<Vec<String>>>,
    /// A list of JSON objects containing incident specific properties: * `id`: the id of the incident * `activityId`: the activity id in which the incident occurred
    #[serde(rename = "incidents", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incidents: Option<Option<Vec<models::ActivityInstanceIncidentDto>>>,
}

impl TransitionInstanceDto {
    /// A JSON object corresponding to the Activity Instance tree of the given process instance.
    pub fn new() -> TransitionInstanceDto {
        TransitionInstanceDto {
            id: None,
            parent_activity_instance_id: None,
            activity_id: None,
            activity_name: None,
            activity_type: None,
            process_instance_id: None,
            process_definition_id: None,
            execution_id: None,
            incident_ids: None,
            incidents: None,
        }
    }
}

