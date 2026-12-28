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
pub struct MetricsIntervalResultDto {
    /// The interval timestamp.
    #[serde(rename = "timestamp", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub timestamp: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The name of the metric.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// The reporter of the metric. `null` if the metrics are aggregated by reporter.
    #[serde(rename = "reporter", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub reporter: Option<Option<String>>,
    /// The value of the metric aggregated by the interval.
    #[serde(rename = "value", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub value: Option<Option<i64>>,
}

impl MetricsIntervalResultDto {
    pub fn new() -> MetricsIntervalResultDto {
        MetricsIntervalResultDto {
            timestamp: None,
            name: None,
            reporter: None,
            value: None,
        }
    }
}

