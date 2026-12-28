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

/// HistoricBatchQueryDto : Query for the historic batches to set the removal time for.
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct HistoricBatchQueryDto {
    /// Filter by batch id.
    #[serde(rename = "batchId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_id: Option<Option<String>>,
    /// Filter by batch type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/batch/#creating-a-batch) for more information about batch types.
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<String>>,
    ///  Filter completed or not completed batches. If the value is `true`, only completed batches, i.e., end time is set, are returned. Otherwise, if the value is `false`, only running batches, i.e., end time is null, are returned.
    #[serde(rename = "completed", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub completed: Option<Option<bool>>,
    /// Filter by a comma-separated list of tenant ids. A batch matches if it has one of the given tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include batches which belong to no tenant. Value can effectively only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// An array of criteria to sort the result by. Each element of the array is                        an object that specifies one ordering. The position in the array                        identifies the rank of an ordering, i.e., whether it is primary, secondary,                        etc. Has no effect for the `/count` endpoint
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::HistoricBatchQueryDtoSortingInner>>>,
}

impl HistoricBatchQueryDto {
    /// Query for the historic batches to set the removal time for.
    pub fn new() -> HistoricBatchQueryDto {
        HistoricBatchQueryDto {
            batch_id: None,
            r#type: None,
            completed: None,
            tenant_id_in: None,
            without_tenant_id: None,
            sorting: None,
        }
    }
}

