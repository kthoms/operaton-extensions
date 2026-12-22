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

/// HistoricJobLogQueryDto : A Historic Job Log instance query which defines a list of Historic Job Log instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct HistoricJobLogQueryDto {
    /// Filter by historic job log id.
    #[serde(rename = "logId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub log_id: Option<Option<String>>,
    /// Filter by job id.
    #[serde(rename = "jobId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_id: Option<Option<String>>,
    /// Filter by job exception message.
    #[serde(rename = "jobExceptionMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_exception_message: Option<Option<String>>,
    /// Filter by job definition id.
    #[serde(rename = "jobDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_id: Option<Option<String>>,
    /// Filter by job definition type. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/the-job-executor/#job-creation) for more information about job definition types.
    #[serde(rename = "jobDefinitionType", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_type: Option<Option<String>>,
    /// Filter by job definition configuration.
    #[serde(rename = "jobDefinitionConfiguration", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_definition_configuration: Option<Option<String>>,
    /// Only include historic job logs which belong to one of the passed activity ids.
    #[serde(rename = "activityIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id_in: Option<Option<Vec<String>>>,
    /// Only include historic job logs which belong to failures of one of the passed activity ids.
    #[serde(rename = "failedActivityIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub failed_activity_id_in: Option<Option<Vec<String>>>,
    /// Only include historic job logs which belong to one of the passed execution ids.
    #[serde(rename = "executionIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id_in: Option<Option<Vec<String>>>,
    /// Filter by process instance id.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Filter by process definition id.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Filter by process definition key.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Filter by deployment id.
    #[serde(rename = "deploymentId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deployment_id: Option<Option<String>>,
    /// Only include historic job log entries which belong to one of the passed and comma- separated tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include historic job log entries that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Filter by hostname.
    #[serde(rename = "hostname", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub hostname: Option<Option<String>>,
    /// Only include logs for which the associated job had a priority lower than or equal to the given value. Value must be a valid `long` value.
    #[serde(rename = "jobPriorityLowerThanOrEquals", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_priority_lower_than_or_equals: Option<Option<i64>>,
    /// Only include logs for which the associated job had a priority higher than or equal to the given value. Value must be a valid `long` value.
    #[serde(rename = "jobPriorityHigherThanOrEquals", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub job_priority_higher_than_or_equals: Option<Option<i64>>,
    /// Only include creation logs. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "creationLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub creation_log: Option<Option<bool>>,
    /// Only include failure logs. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "failureLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub failure_log: Option<Option<bool>>,
    /// Only include success logs. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "successLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub success_log: Option<Option<bool>>,
    /// Only include deletion logs. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "deletionLog", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub deletion_log: Option<Option<bool>>,
    /// An array of criteria to sort the result by. Each element of the array is                        an object that specifies one ordering. The position in the array                        identifies the rank of an ordering, i.e., whether it is primary, secondary,                        etc. Sorting has no effect for `count` endpoints
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::HistoricJobLogQueryDtoSortingInner>>>,
}

impl HistoricJobLogQueryDto {
    /// A Historic Job Log instance query which defines a list of Historic Job Log instances
    pub fn new() -> HistoricJobLogQueryDto {
        HistoricJobLogQueryDto {
            log_id: None,
            job_id: None,
            job_exception_message: None,
            job_definition_id: None,
            job_definition_type: None,
            job_definition_configuration: None,
            activity_id_in: None,
            failed_activity_id_in: None,
            execution_id_in: None,
            process_instance_id: None,
            process_definition_id: None,
            process_definition_key: None,
            deployment_id: None,
            tenant_id_in: None,
            without_tenant_id: None,
            hostname: None,
            job_priority_lower_than_or_equals: None,
            job_priority_higher_than_or_equals: None,
            creation_log: None,
            failure_log: None,
            success_log: None,
            deletion_log: None,
            sorting: None,
        }
    }
}

