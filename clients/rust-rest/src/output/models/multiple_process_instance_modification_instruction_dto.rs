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
pub struct MultipleProcessInstanceModificationInstructionDto {
    /// **Mandatory**. One of the following values: `cancel`, `startBeforeActivity`, `startAfterActivity`, `startTransition`.  * A cancel instruction requests cancellation of a single activity instance or all instances of one activity. * A startBeforeActivity instruction requests to enter a given activity. * A startAfterActivity instruction requests to execute the single outgoing sequence flow of a given activity. * A startTransition instruction requests to execute a specific sequence flow.
    #[serde(rename = "type")]
    pub r#type: Type,
    /// Can be used with instructions of types `startTransition`. Specifies the sequence flow to start.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// Can be used with instructions of types `startTransition`. Specifies the sequence flow to start.
    #[serde(rename = "transitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub transition_id: Option<Option<String>>,
    /// Can be used with instructions of type cancel. Prevents the deletion of new created activity instances.
    #[serde(rename = "cancelCurrentActiveActivityInstances", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub cancel_current_active_activity_instances: Option<Option<bool>>,
}

impl MultipleProcessInstanceModificationInstructionDto {
    pub fn new(r#type: Type) -> MultipleProcessInstanceModificationInstructionDto {
        MultipleProcessInstanceModificationInstructionDto {
            r#type,
            activity_id: None,
            transition_id: None,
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

