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

/// ExternalTaskQueryDto : A JSON object with the following properties:
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct ExternalTaskQueryDto {
    /// Filter by an external task's id.
    #[serde(rename = "externalTaskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub external_task_id: Option<Option<String>>,
    /// Filter by the comma-separated list of external task ids.
    #[serde(rename = "externalTaskIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub external_task_id_in: Option<Option<Vec<String>>>,
    /// Filter by an external task topic.
    #[serde(rename = "topicName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub topic_name: Option<Option<String>>,
    /// Filter by the id of the worker that the task was most recently locked by.
    #[serde(rename = "workerId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub worker_id: Option<Option<String>>,
    /// Only include external tasks that are currently locked (i.e., they have a lock time and it has not expired). Value may only be `true`, as `false` matches any external task.
    #[serde(rename = "locked", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub locked: Option<Option<bool>>,
    /// Only include external tasks that are currently not locked (i.e., they have no lock or it has expired). Value may only be `true`, as `false` matches any external task.
    #[serde(rename = "notLocked", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub not_locked: Option<Option<bool>>,
    /// Only include external tasks that have a positive (&gt; 0) number of retries (or `null`). Value may only be `true`, as `false` matches any external task.
    #[serde(rename = "withRetriesLeft", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_retries_left: Option<Option<bool>>,
    /// Only include external tasks that have 0 retries. Value may only be `true`, as `false` matches any external task.
    #[serde(rename = "noRetriesLeft", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub no_retries_left: Option<Option<bool>>,
    /// Restrict to external tasks that have a lock that expires after a given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "lockExpirationAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub lock_expiration_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to external tasks that have a lock that expires before a given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "lockExpirationBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub lock_expiration_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Filter by the id of the activity that an external task is created for.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// Filter by the comma-separated list of ids of the activities that an external task is created for.
    #[serde(rename = "activityIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id_in: Option<Option<Vec<String>>>,
    /// Filter by the id of the execution that an external task belongs to.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// Filter by the id of the process instance that an external task belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Filter by a comma-separated list of process instance ids that an external task may belong to.
    #[serde(rename = "processInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id_in: Option<Option<Vec<String>>>,
    /// Filter by the id of the process definition that an external task belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Filter by a comma-separated list of tenant ids. An external task must have one of the given tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include active tasks. Value may only be `true`, as `false` matches any external task.
    #[serde(rename = "active", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub active: Option<Option<bool>>,
    /// Only include suspended tasks. Value may only be `true`, as `false` matches any external task.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// Only include jobs with a priority higher than or equal to the given value. Value must be a valid `long` value.
    #[serde(rename = "priorityHigherThanOrEquals", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority_higher_than_or_equals: Option<Option<i64>>,
    /// Only include jobs with a priority lower than or equal to the given value. Value must be a valid `long` value.
    #[serde(rename = "priorityLowerThanOrEquals", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority_lower_than_or_equals: Option<Option<i64>>,
    /// Restrict to tasks that belong to a process definition with the given key.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Restrict to tasks that belong to a process definition with one of the given keys. The keys need to be in a comma-separated list.
    #[serde(rename = "processDefinitionKeyIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that belong to a process definition with the given name.
    #[serde(rename = "processDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_name: Option<Option<String>>,
    /// Restrict to tasks that have a process definition name that has the parameter value as a substring.
    #[serde(rename = "processDefinitionNameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_name_like: Option<Option<String>>,
    /// Match all variable names in this query case-insensitively. If set `variableName` and `variablename` are treated as equal.
    #[serde(rename = "variableNamesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_names_ignore_case: Option<Option<bool>>,
    /// Match all variable values in this query case-insensitively. If set `variableValue` and `variablevalue` are treated as equal.
    #[serde(rename = "variableValuesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_values_ignore_case: Option<Option<bool>>,
    /// A JSON array to only include tasks that belong to a process instance with variables with certain values. The array consists of JSON objects with three properties `name`, `operator` and `value`. `name` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. `value` may be of type `String`, `Number` or `Boolean`.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`; `notLike`. `key` and `value` may not contain underscore or comma characters.
    #[serde(rename = "processVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_variables: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// A JSON array of criteria to sort the result by. Each element of the array is a JSON object that                     specifies one ordering. The position in the array identifies the rank of an ordering, i.e., whether                     it is primary, secondary, etc. The ordering objects have the following properties:                      **Note:** The `sorting` properties will not be applied to the External Task count query.
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::ExternalTaskQueryDtoSortingInner>>>,
}

impl ExternalTaskQueryDto {
    /// A JSON object with the following properties:
    pub fn new() -> ExternalTaskQueryDto {
        ExternalTaskQueryDto {
            external_task_id: None,
            external_task_id_in: None,
            topic_name: None,
            worker_id: None,
            locked: None,
            not_locked: None,
            with_retries_left: None,
            no_retries_left: None,
            lock_expiration_after: None,
            lock_expiration_before: None,
            activity_id: None,
            activity_id_in: None,
            execution_id: None,
            process_instance_id: None,
            process_instance_id_in: None,
            process_definition_id: None,
            tenant_id_in: None,
            active: None,
            suspended: None,
            priority_higher_than_or_equals: None,
            priority_lower_than_or_equals: None,
            process_definition_key: None,
            process_definition_key_in: None,
            process_definition_name: None,
            process_definition_name_like: None,
            variable_names_ignore_case: None,
            variable_values_ignore_case: None,
            process_variables: None,
            sorting: None,
        }
    }
}

