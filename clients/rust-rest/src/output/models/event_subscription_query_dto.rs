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

/// EventSubscriptionQueryDto : A event subscription query which retrieves a list of event subscriptions
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct EventSubscriptionQueryDto {
    /// The id of the event subscription.
    #[serde(rename = "eventSubscriptionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub event_subscription_id: Option<Option<String>>,
    /// The name of the event this subscription belongs to as defined in the process model.
    #[serde(rename = "eventName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub event_name: Option<Option<String>>,
    /// The type of the event subscription.
    #[serde(rename = "eventType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub event_type: Option<Option<EventType>>,
    /// The execution that is subscribed on the referenced event.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// The process instance this subscription belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The identifier of the activity that this event subscription belongs to. This could for example be the id of a receive task.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// Filter by a comma-separated list of tenant ids. Only select subscriptions that belong to one of the given tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only select subscriptions which have no tenant id. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Select event subscriptions which have no tenant id. Can be used in combination with tenantIdIn parameter. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "includeEventSubscriptionsWithoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub include_event_subscriptions_without_tenant_id: Option<Option<bool>>,
    /// Apply sorting of the result
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::EventSubscriptionQueryDtoSortingInner>>>,
}

impl EventSubscriptionQueryDto {
    /// A event subscription query which retrieves a list of event subscriptions
    pub fn new() -> EventSubscriptionQueryDto {
        EventSubscriptionQueryDto {
            event_subscription_id: None,
            event_name: None,
            event_type: None,
            execution_id: None,
            process_instance_id: None,
            activity_id: None,
            tenant_id_in: None,
            without_tenant_id: None,
            include_event_subscriptions_without_tenant_id: None,
            sorting: None,
        }
    }
}
/// The type of the event subscription.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum EventType {
    #[serde(rename = "message")]
    Message,
    #[serde(rename = "signal")]
    Signal,
    #[serde(rename = "compensate")]
    Compensate,
    #[serde(rename = "conditional")]
    Conditional,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for EventType {
    fn default() -> EventType {
        Self::Message
    }
}

