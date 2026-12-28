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
pub struct JobDuedateDto {
    /// The date to set when the job has the next execution.
    #[serde(rename = "duedate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub duedate: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// A boolean value to indicate if modifications to the due date should cascade to subsequent jobs. (e.g. Modify the due date of a timer by +15 minutes. This flag indicates if a +15 minutes should be applied to all subsequent timers.) This flag only affects timer jobs and only works if due date is not null. Default: `false`
    #[serde(rename = "cascade", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub cascade: Option<Option<bool>>,
}

impl JobDuedateDto {
    pub fn new() -> JobDuedateDto {
        JobDuedateDto {
            duedate: None,
            cascade: None,
        }
    }
}

