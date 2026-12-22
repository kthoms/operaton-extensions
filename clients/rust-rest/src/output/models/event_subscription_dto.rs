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
pub struct EventSubscriptionDto {
    /// The id of the event subscription.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The type of the event subscription.
    #[serde(rename = "eventType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub event_type: Option<Option<String>>,
    /// The name of the event this subscription belongs to as defined in the process model.
    #[serde(rename = "eventName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub event_name: Option<Option<String>>,
    /// The execution that is subscribed on the referenced event.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The process instance this subscription belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The identifier of the activity that this event subscription belongs to. This could for example be the id of a receive task.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The time this event subscription was created.
    #[serde(rename = "createdDate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub created_date: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The id of the tenant this event subscription belongs to. Can be `null` if the subscription belongs to no single tenant.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
}

impl EventSubscriptionDto {
    pub fn new() -> EventSubscriptionDto {
        EventSubscriptionDto {
            id: None,
            event_type: None,
            event_name: None,
            execution_id: None,
            process_instance_id: None,
            activity_id: None,
            created_date: None,
            tenant_id: None,
        }
    }
}

