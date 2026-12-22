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
pub struct HistoryCleanupConfigurationDto {
    /// Start time of the current or next batch window. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "batchWindowStartTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_window_start_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// End time of the current or next batch window. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "batchWindowEndTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_window_end_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Indicates whether the engine node participates in history cleanup or not. The default is `true`. Participation can be disabled via [Process Engine Configuration](https://docs.operaton.org/docs/documentation/reference/deployment-descriptors/tags/process-engine/#history-cleanup-enabled).  For more details, see [Cleanup Execution Participation per Node](https://docs.operaton.org/docs/documentation/user-guide/process-engine/history/history-cleanup#cleanup-execution-participation-per-node).
    #[serde(rename = "enabled", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub enabled: Option<Option<bool>>,
}

impl HistoryCleanupConfigurationDto {
    pub fn new() -> HistoryCleanupConfigurationDto {
        HistoryCleanupConfigurationDto {
            batch_window_start_time: None,
            batch_window_end_time: None,
            enabled: None,
        }
    }
}

