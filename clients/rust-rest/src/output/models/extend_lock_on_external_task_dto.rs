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
pub struct ExtendLockOnExternalTaskDto {
    /// **Mandatory.** The ID of the worker who is performing the operation on the external task. If the task is already locked, must match the id of the worker who has most recently locked the task.
    #[serde(rename = "workerId", skip_serializing_if = "Option::is_none")]
    pub worker_id: Option<String>,
    /// An amount of time (in milliseconds). This is the new lock duration starting from the current moment.
    #[serde(rename = "newDuration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub new_duration: Option<Option<i64>>,
}

impl ExtendLockOnExternalTaskDto {
    pub fn new() -> ExtendLockOnExternalTaskDto {
        ExtendLockOnExternalTaskDto {
            worker_id: None,
            new_duration: None,
        }
    }
}

