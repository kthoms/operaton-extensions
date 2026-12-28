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

/// ActivityInstanceDto : A JSON object corresponding to the Activity Instance tree of the given process instance.
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct ActivityInstanceDto {
    /// The id of the activity instance.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the parent activity instance, for example a sub process instance.
    #[serde(rename = "parentActivityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub parent_activity_instance_id: Option<Option<String>>,
    /// The id of the activity.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The name of the activity
    #[serde(rename = "activityName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_name: Option<Option<String>>,
    /// The name of the activity. This property is deprecated. Please use 'activityName'.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The type of activity (corresponds to the XML element name in the BPMN 2.0, e.g., 'userTask')
    #[serde(rename = "activityType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_type: Option<Option<String>>,
    /// The id of the process instance this activity instance is part of.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the process definition.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// A list of child activity instances.
    #[serde(rename = "childActivityInstances", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub child_activity_instances: Option<Option<Vec<models::ActivityInstanceDto>>>,
    /// A list of child transition instances. A transition instance represents an execution waiting in an asynchronous continuation.
    #[serde(rename = "childTransitionInstances", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub child_transition_instances: Option<Option<Vec<models::TransitionInstanceDto>>>,
    /// A list of execution ids.
    #[serde(rename = "executionIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_ids: Option<Option<Vec<String>>>,
    /// A list of incident ids.
    #[serde(rename = "incidentIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incident_ids: Option<Option<Vec<String>>>,
    /// A list of JSON objects containing incident specific properties: * `id`: the id of the incident * `activityId`: the activity id in which the incident occurred
    #[serde(rename = "incidents", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub incidents: Option<Option<Vec<models::ActivityInstanceIncidentDto>>>,
}

impl ActivityInstanceDto {
    /// A JSON object corresponding to the Activity Instance tree of the given process instance.
    pub fn new() -> ActivityInstanceDto {
        ActivityInstanceDto {
            id: None,
            parent_activity_instance_id: None,
            activity_id: None,
            activity_name: None,
            name: None,
            activity_type: None,
            process_instance_id: None,
            process_definition_id: None,
            child_activity_instances: None,
            child_transition_instances: None,
            execution_ids: None,
            incident_ids: None,
            incidents: None,
        }
    }
}

