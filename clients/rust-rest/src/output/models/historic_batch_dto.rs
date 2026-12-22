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
pub struct HistoricBatchDto {
    /// The id of the batch.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The type of the batch. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/batch/#creating-a-batch) for more information about batch types.
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<String>>,
    ///  The total jobs of a batch is the number of batch execution jobs required to complete the batch. 
    #[serde(rename = "totalJobs", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub total_jobs: Option<Option<i32>>,
    ///  The number of batch execution jobs created per seed job invocation. The batch seed job is invoked until it has created all batch execution jobs required by the batch (see `totalJobs` property). 
    #[serde(rename = "batchJobsPerSeed", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_jobs_per_seed: Option<Option<i32>>,
    ///  Every batch execution job invokes the command executed by the batch `invocationsPerBatchJob` times. E.g., for a process instance migration batch this specifies the number of process instances which are migrated per batch execution job. 
    #[serde(rename = "invocationsPerBatchJob", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub invocations_per_batch_job: Option<Option<i32>>,
    /// The job definition id for the seed jobs of this batch.
    #[serde(rename = "seedJobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub seed_job_definition_id: Option<Option<String>>,
    /// The job definition id for the monitor jobs of this batch.
    #[serde(rename = "monitorJobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub monitor_job_definition_id: Option<Option<String>>,
    /// The job definition id for the batch execution jobs of this batch.
    #[serde(rename = "batchJobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub batch_job_definition_id: Option<Option<String>>,
    /// The tenant id of the batch.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The batch creator's user id.
    #[serde(rename = "createUserId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub create_user_id: Option<Option<String>>,
    /// The time the batch was started. Default format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`. For further information, please see the [documentation](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/)
    #[serde(rename = "startTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub start_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time the batch execution was started, i.e., at least one batch job has been executed. Default format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`. For further information, please see the [documentation] (https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/)
    #[serde(rename = "executionStartTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_start_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time the batch ended. Default format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`. For further information, please see the [documentation](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/)
    #[serde(rename = "endTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub end_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time after which the historic batch should be removed by the History Cleanup job. Default format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`. For further information, please see the [documentation](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/)
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
}

impl HistoricBatchDto {
    pub fn new() -> HistoricBatchDto {
        HistoricBatchDto {
            id: None,
            r#type: None,
            total_jobs: None,
            batch_jobs_per_seed: None,
            invocations_per_batch_job: None,
            seed_job_definition_id: None,
            monitor_job_definition_id: None,
            batch_job_definition_id: None,
            tenant_id: None,
            create_user_id: None,
            start_time: None,
            execution_start_time: None,
            end_time: None,
            removal_time: None,
        }
    }
}

