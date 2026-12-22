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
pub struct SetRemovalTimeToHistoricProcessInstancesDto {
    /// The date for which the instances shall be removed. Value may not be `null`.  **Note:** Cannot be set in conjunction with `clearedRemovalTime` or `calculatedRemovalTime`.
    #[serde(rename = "absoluteRemovalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub absolute_removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Sets the removal time to `null`. Value may only be `true`, as `false` is the default behavior.  **Note:** Cannot be set in conjunction with `absoluteRemovalTime` or `calculatedRemovalTime`.
    #[serde(rename = "clearedRemovalTime", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub cleared_removal_time: Option<Option<bool>>,
    /// The removal time is calculated based on the engine's configuration settings. Value may only be `true`, as `false` is the default behavior.  **Note:** Cannot be set in conjunction with `absoluteRemovalTime` or `clearedRemovalTime`.
    #[serde(rename = "calculatedRemovalTime", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub calculated_removal_time: Option<Option<bool>>,
    /// The id of the process instance.
    #[serde(rename = "historicProcessInstanceIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub historic_process_instance_ids: Option<Option<Vec<String>>>,
    #[serde(rename = "historicProcessInstanceQuery", skip_serializing_if = "Option::is_none")]
    pub historic_process_instance_query: Option<Box<models::HistoricProcessInstanceQueryDto>>,
    /// Sets the removal time to all historic process instances in the hierarchy. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "hierarchical", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub hierarchical: Option<Option<bool>>,
    /// Handles removal time updates in chunks, taking into account the defined size in `removalTimeUpdateChunkSize` in the process engine configuration. The size of the  chunks can also be overridden per call with the `updateChunkSize` parameter. Enabling this option can lead to multiple executions of the resulting jobs, preventing the database transaction from timing out by limiting the number of rows to update. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "updateInChunks", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub update_in_chunks: Option<Option<bool>>,
    /// Defines the size of the chunks in which removal time updates are processed. The value must be a positive integer between `1` and `500`. This only has an  effect if `updateInChunks` is set to `true`. If undefined, the operation uses the  `removalTimeUpdateChunkSize` defined in the process engine configuration.
    #[serde(rename = "updateChunkSize", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub update_chunk_size: Option<Option<i32>>,
}

impl SetRemovalTimeToHistoricProcessInstancesDto {
    pub fn new() -> SetRemovalTimeToHistoricProcessInstancesDto {
        SetRemovalTimeToHistoricProcessInstancesDto {
            absolute_removal_time: None,
            cleared_removal_time: None,
            calculated_removal_time: None,
            historic_process_instance_ids: None,
            historic_process_instance_query: None,
            hierarchical: None,
            update_in_chunks: None,
            update_chunk_size: None,
        }
    }
}

