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
pub struct HistoricActivityStatisticsDto {
    /// The id of the activity the results are aggregated for.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The total number of all running instances of the activity.
    #[serde(rename = "instances", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub instances: Option<Option<i64>>,
    /// The total number of all canceled instances of the activity. **Note:** Will be `0` (not `null`), if canceled activity instances were excluded.
    #[serde(rename = "canceled", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub canceled: Option<Option<i64>>,
    /// The total number of all finished instances of the activity. **Note:** Will be `0` (not `null`), if finished activity instances were excluded.
    #[serde(rename = "finished", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub finished: Option<Option<i64>>,
    /// The total number of all instances which completed a scope of the activity. **Note:** Will be `0` (not `null`), if activity instances which completed a scope were excluded.
    #[serde(rename = "completeScope", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub complete_scope: Option<Option<i64>>,
    /// The total number of open incidents for the activity. **Note:** Will be `0` (not `null`), if `incidents` is set to `false`.
    #[serde(rename = "openIncidents", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub open_incidents: Option<Option<i64>>,
    /// The total number of resolved incidents for the activity. **Note:** Will be `0` (not `null`), if `incidents` is set to `false`.
    #[serde(rename = "resolvedIncidents", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub resolved_incidents: Option<Option<i64>>,
    /// The total number of deleted incidents for the activity. **Note:** Will be `0` (not `null`), if `incidents` is set to `false`.
    #[serde(rename = "deletedIncidents", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deleted_incidents: Option<Option<i64>>,
}

impl HistoricActivityStatisticsDto {
    pub fn new() -> HistoricActivityStatisticsDto {
        HistoricActivityStatisticsDto {
            id: None,
            instances: None,
            canceled: None,
            finished: None,
            complete_scope: None,
            open_incidents: None,
            resolved_incidents: None,
            deleted_incidents: None,
        }
    }
}

