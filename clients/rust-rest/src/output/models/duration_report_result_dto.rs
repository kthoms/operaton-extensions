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
pub struct DurationReportResultDto {
    /// Specifies a timespan within a year. **Note:** The period must be interpreted in conjunction with the returned `periodUnit`.
    #[serde(rename = "period", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub period: Option<Option<i32>>,
    /// The unit of the given period. Possible values are `MONTH` and `QUARTER`.
    #[serde(rename = "periodUnit", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub period_unit: Option<Option<PeriodUnit>>,
    /// The smallest duration in milliseconds of all completed process instances which were started in the given period.
    #[serde(rename = "minimum", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub minimum: Option<Option<i64>>,
    /// The greatest duration in milliseconds of all completed process instances which were started in the given period.
    #[serde(rename = "maximum", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub maximum: Option<Option<i64>>,
    /// The average duration in milliseconds of all completed process instances which were started in the given period.
    #[serde(rename = "average", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub average: Option<Option<i64>>,
}

impl DurationReportResultDto {
    pub fn new() -> DurationReportResultDto {
        DurationReportResultDto {
            period: None,
            period_unit: None,
            minimum: None,
            maximum: None,
            average: None,
        }
    }
}
/// The unit of the given period. Possible values are `MONTH` and `QUARTER`.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum PeriodUnit {
    #[serde(rename = "MONTH")]
    Month,
    #[serde(rename = "QUARTER")]
    Quarter,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for PeriodUnit {
    fn default() -> PeriodUnit {
        Self::Month
    }
}

