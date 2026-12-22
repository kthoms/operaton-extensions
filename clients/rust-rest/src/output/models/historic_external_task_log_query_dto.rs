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

/// HistoricExternalTaskLogQueryDto : A Historic External Task Log instance query which defines a list of Historic External Task Log instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct HistoricExternalTaskLogQueryDto {
    /// Filter by historic external task log id.
    #[serde(rename = "logId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub log_id: Option<Option<String>>,
    /// Filter by external task id.
    #[serde(rename = "externalTaskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub external_task_id: Option<Option<String>>,
    /// Filter by an external task topic.
    #[serde(rename = "topicName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub topic_name: Option<Option<String>>,
    /// Filter by the id of the worker that the task was most recently locked by.
    #[serde(rename = "workerId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub worker_id: Option<Option<String>>,
    /// Filter by external task exception message.
    #[serde(rename = "errorMessage", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub error_message: Option<Option<String>>,
    /// Only include historic external task logs which belong to one of the passed activity ids.
    #[serde(rename = "activityIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id_in: Option<Option<Vec<String>>>,
    /// Only include historic external task logs which belong to one of the passed activity instance ids.
    #[serde(rename = "activityInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id_in: Option<Option<Vec<String>>>,
    /// Only include historic external task logs which belong to one of the passed execution ids.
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
    /// Only include historic external task log entries which belong to one of the passed and comma-separated tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include historic external task log entries that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Only include logs for which the associated external task had a priority lower than or equal to the given value. Value must be a valid `long` value.
    #[serde(rename = "priorityLowerThanOrEquals", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority_lower_than_or_equals: Option<Option<i64>>,
    /// Only include logs for which the associated external task had a priority higher than or equal to the given value. Value must be a valid `long` value.
    #[serde(rename = "priorityHigherThanOrEquals", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority_higher_than_or_equals: Option<Option<i64>>,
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
    /// An array of criteria to sort the result by. Each element of the array is                        an object that specifies one ordering. The position in the array                        identifies the rank of an ordering, i.e., whether it is primary, secondary,                        etc. Sorting has no effect for `count` endpoints.
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::HistoricExternalTaskLogQueryDtoSortingInner>>>,
}

impl HistoricExternalTaskLogQueryDto {
    /// A Historic External Task Log instance query which defines a list of Historic External Task Log instances
    pub fn new() -> HistoricExternalTaskLogQueryDto {
        HistoricExternalTaskLogQueryDto {
            log_id: None,
            external_task_id: None,
            topic_name: None,
            worker_id: None,
            error_message: None,
            activity_id_in: None,
            activity_instance_id_in: None,
            execution_id_in: None,
            process_instance_id: None,
            process_definition_id: None,
            process_definition_key: None,
            tenant_id_in: None,
            without_tenant_id: None,
            priority_lower_than_or_equals: None,
            priority_higher_than_or_equals: None,
            creation_log: None,
            failure_log: None,
            success_log: None,
            deletion_log: None,
            sorting: None,
        }
    }
}

