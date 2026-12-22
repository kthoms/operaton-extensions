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
pub struct AbstractSetRemovalTimeDto {
    /// The date for which the instances shall be removed. Value may not be `null`.  **Note:** Cannot be set in conjunction with `clearedRemovalTime` or `calculatedRemovalTime`.
    #[serde(rename = "absoluteRemovalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub absolute_removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Sets the removal time to `null`. Value may only be `true`, as `false` is the default behavior.  **Note:** Cannot be set in conjunction with `absoluteRemovalTime` or `calculatedRemovalTime`.
    #[serde(rename = "clearedRemovalTime", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub cleared_removal_time: Option<Option<bool>>,
    /// The removal time is calculated based on the engine's configuration settings. Value may only be `true`, as `false` is the default behavior.  **Note:** Cannot be set in conjunction with `absoluteRemovalTime` or `clearedRemovalTime`.
    #[serde(rename = "calculatedRemovalTime", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub calculated_removal_time: Option<Option<bool>>,
}

impl AbstractSetRemovalTimeDto {
    pub fn new() -> AbstractSetRemovalTimeDto {
        AbstractSetRemovalTimeDto {
            absolute_removal_time: None,
            cleared_removal_time: None,
            calculated_removal_time: None,
        }
    }
}

