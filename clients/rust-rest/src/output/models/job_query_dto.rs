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

/// JobQueryDto : A Job instance query which defines a list of Job instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct JobQueryDto {
    /// Filter by job id.
    #[serde(rename = "jobId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_id: Option<Option<String>>,
    /// Filter by a  list of job ids.
    #[serde(rename = "jobIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_ids: Option<Option<Vec<String>>>,
    /// Only select jobs which exist for the given job definition.
    #[serde(rename = "jobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_id: Option<Option<String>>,
    /// Only select jobs which exist for the given process instance.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Only select jobs which exist for the given  list of process instance ids.
    #[serde(rename = "processInstanceIds", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_ids: Option<Option<Vec<String>>>,
    /// Only select jobs which exist for the given execution.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// Filter by the id of the process definition the jobs run on.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Filter by the key of the process definition the jobs run on.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Only select jobs which exist for an activity with the given id.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// Only select jobs which have retries left. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withRetriesLeft", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_retries_left: Option<Option<bool>>,
    /// Only select jobs which are executable, i.e., retries > 0 and due date is `null` or due date is in the past. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "executable", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub executable: Option<Option<bool>>,
    /// Only select jobs that are timers. Cannot be used together with `messages`. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "timers", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub timers: Option<Option<bool>>,
    /// Only select jobs that are messages. Cannot be used together with `timers`. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "messages", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub messages: Option<Option<bool>>,
    /// Only select jobs where the due date is lower or higher than the given date. 
    #[serde(rename = "dueDates", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub due_dates: Option<Option<Vec<models::JobConditionQueryParameterDto>>>,
    /// Only select jobs created before or after the given date. 
    #[serde(rename = "createTimes", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub create_times: Option<Option<Vec<models::JobConditionQueryParameterDto>>>,
    /// Only select jobs that failed due to an exception. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withException", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_exception: Option<Option<bool>>,
    /// Only select jobs that failed due to an exception with the given message.
    #[serde(rename = "exceptionMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub exception_message: Option<Option<String>>,
    /// Only select jobs that failed due to an exception at an activity with the given id.
    #[serde(rename = "failedActivityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub failed_activity_id: Option<Option<String>>,
    /// Only select jobs which have no retries left. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "noRetriesLeft", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub no_retries_left: Option<Option<bool>>,
    /// Only include active jobs. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "active", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub active: Option<Option<bool>>,
    /// Only include suspended jobs. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// Only include jobs with a priority lower than or equal to the given value. Value must be a valid `long` value.
    #[serde(rename = "priorityLowerThanOrEquals", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority_lower_than_or_equals: Option<Option<i64>>,
    /// Only include jobs with a priority higher than or equal to the given value. Value must be a valid `long` value.
    #[serde(rename = "priorityHigherThanOrEquals", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority_higher_than_or_equals: Option<Option<i64>>,
    /// Only include jobs which belong to one of the passed  tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include jobs which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Include jobs which belong to no tenant. Can be used in combination with `tenantIdIn`. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "includeJobsWithoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub include_jobs_without_tenant_id: Option<Option<bool>>,
    /// Only select jobs which are acquired, i.e.,  lock expiration date is not null, lock expiration date is in future. Value may only be `true`, as `false` is the default behavior. This does not take account if the job is suspended. This filter can be used with the suspension filter.
    #[serde(rename = "acquired", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub acquired: Option<Option<bool>>,
    /// An array of criteria to sort the result by. Each element of the array is                        an object that specifies one ordering. The position in the array                        identifies the rank of an ordering, i.e., whether it is primary, secondary,                        etc. Does not have an effect for the `count` endpoint.
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::JobQueryDtoSortingInner>>>,
}

impl JobQueryDto {
    /// A Job instance query which defines a list of Job instances
    pub fn new() -> JobQueryDto {
        JobQueryDto {
            job_id: None,
            job_ids: None,
            job_definition_id: None,
            process_instance_id: None,
            process_instance_ids: None,
            execution_id: None,
            process_definition_id: None,
            process_definition_key: None,
            activity_id: None,
            with_retries_left: None,
            executable: None,
            timers: None,
            messages: None,
            due_dates: None,
            create_times: None,
            with_exception: None,
            exception_message: None,
            failed_activity_id: None,
            no_retries_left: None,
            active: None,
            suspended: None,
            priority_lower_than_or_equals: None,
            priority_higher_than_or_equals: None,
            tenant_id_in: None,
            without_tenant_id: None,
            include_jobs_without_tenant_id: None,
            acquired: None,
            sorting: None,
        }
    }
}

