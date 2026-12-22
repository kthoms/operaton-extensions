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
pub struct ProcessInstanceModificationInstructionDto {
    /// **Mandatory**. One of the following values: `cancel`, `startBeforeActivity`, `startAfterActivity`, `startTransition`.  * A cancel instruction requests cancellation of a single activity instance or all instances of one activity. * A startBeforeActivity instruction requests to enter a given activity. * A startAfterActivity instruction requests to execute the single outgoing sequence flow of a given activity. * A startTransition instruction requests to execute a specific sequence flow.
    #[serde(rename = "type")]
    pub r#type: Type,
    #[serde(rename = "variables", skip_serializing_if = "Option::is_none")]
    pub variables: Option<Box<models::TriggerVariableValueDto>>,
    /// Can be used with instructions of types `startTransition`. Specifies the sequence flow to start.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// Can be used with instructions of types `startTransition`. Specifies the sequence flow to start.
    #[serde(rename = "transitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub transition_id: Option<Option<String>>,
    /// Can be used with instructions of type `cancel`. Specifies the activity instance to cancel. Valid values are the activity instance IDs supplied by the [Get Activity Instance request](#tag/Process-Instance/operation/getActivityInstanceTree).
    #[serde(rename = "activityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id: Option<Option<String>>,
    /// Can be used with instructions of type `cancel`. Specifies the transition instance to cancel. Valid values are the transition instance IDs supplied by the [Get Activity Instance request](#tag/Process-Instance/operation/getActivityInstanceTree).
    #[serde(rename = "transitionInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub transition_instance_id: Option<Option<String>>,
    /// Can be used with instructions of type `startBeforeActivity`, `startAfterActivity`, and `startTransition`. Valid values are the activity instance IDs supplied by the Get Activity Instance request. If there are multiple parent activity instances of the targeted activity, this specifies the ancestor scope in which hierarchy the activity/transition is to be instantiated.  Example: When there are two instances of a subprocess and an activity contained in the subprocess is to be started, this parameter allows to specifiy under which subprocess instance the activity should be started.
    #[serde(rename = "ancestorActivityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub ancestor_activity_instance_id: Option<Option<String>>,
    /// Can be used with instructions of type cancel. Prevents the deletion of new created activity instances.
    #[serde(rename = "cancelCurrentActiveActivityInstances", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub cancel_current_active_activity_instances: Option<Option<bool>>,
}

impl ProcessInstanceModificationInstructionDto {
    pub fn new(r#type: Type) -> ProcessInstanceModificationInstructionDto {
        ProcessInstanceModificationInstructionDto {
            r#type,
            variables: None,
            activity_id: None,
            transition_id: None,
            activity_instance_id: None,
            transition_instance_id: None,
            ancestor_activity_instance_id: None,
            cancel_current_active_activity_instances: None,
        }
    }
}
/// **Mandatory**. One of the following values: `cancel`, `startBeforeActivity`, `startAfterActivity`, `startTransition`.  * A cancel instruction requests cancellation of a single activity instance or all instances of one activity. * A startBeforeActivity instruction requests to enter a given activity. * A startAfterActivity instruction requests to execute the single outgoing sequence flow of a given activity. * A startTransition instruction requests to execute a specific sequence flow.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum Type {
    #[serde(rename = "cancel")]
    Cancel,
    #[serde(rename = "startBeforeActivity")]
    StartBeforeActivity,
    #[serde(rename = "startAfterActivity")]
    StartAfterActivity,
    #[serde(rename = "startTransition")]
    StartTransition,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for Type {
    fn default() -> Type {
        Self::Cancel
    }
}

