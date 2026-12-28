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

/// HistoricDetailQueryDto : A historic detail query which defines a group of historic details.
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct HistoricDetailQueryDto {
    /// Filter by process instance id.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Only include historic details which belong to one of the passed  process instance ids.
    #[serde(rename = "processInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id_in: Option<Option<Vec<String>>>,
    /// Filter by execution id.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// Filter by task id.
    #[serde(rename = "taskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id: Option<Option<String>>,
    /// Filter by activity instance id.
    #[serde(rename = "activityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id: Option<Option<String>>,
    /// Filter by case instance id.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// Filter by case execution id.
    #[serde(rename = "caseExecutionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_execution_id: Option<Option<String>>,
    /// Filter by variable instance id.
    #[serde(rename = "variableInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_instance_id: Option<Option<String>>,
    /// Only include historic details where the variable updates belong to one of the passed  list of variable types. A list of all supported variable types can be found [here](https://docs.operaton.org/docs/documentation/user-guide/process-engine/variables/#supported-variable-values). **Note:** All non-primitive variables are associated with the type `serializable`.
    #[serde(rename = "variableTypeIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_type_in: Option<Option<Vec<String>>>,
    /// Filter by variable name like. Example usage: `variableNameLike(%operaton%)`. The query will match the names of variables in a case-insensitive way.
    #[serde(rename = "variableNameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_name_like: Option<Option<String>>,
    /// Filter by a  list of tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include historic details that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Filter by a user operation id.
    #[serde(rename = "userOperationId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub user_operation_id: Option<Option<String>>,
    /// Only include `HistoricFormFields`. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "formFields", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub form_fields: Option<Option<bool>>,
    /// Only include `HistoricVariableUpdates`. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "variableUpdates", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_updates: Option<Option<bool>>,
    /// Excludes all task-related `HistoricDetails`, so only items which have no task id set will be selected. When this parameter is used together with `taskId`, this call is ignored and task details are not excluded. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "excludeTaskDetails", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub exclude_task_details: Option<Option<bool>>,
    /// Restrict to historic variable updates that contain only initial variable values. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "initial", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub initial: Option<Option<bool>>,
    /// Restrict to historic details that occured before the given date (including the date). Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    #[serde(rename = "occurredBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub occurred_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to historic details that occured after the given date (including the date). Default [format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., 2013-01-23T14:42:45.000+0200.
    #[serde(rename = "occurredAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub occurred_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// A JSON array of criteria to sort the result by. Each element of the array is                     a JSON object that specifies one ordering. The position in the array                     identifies the rank of an ordering, i.e., whether it is primary, secondary,                     etc. Does not have an effect for the `count` endpoint.
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::HistoricDetailQueryDtoSortingInner>>>,
}

impl HistoricDetailQueryDto {
    /// A historic detail query which defines a group of historic details.
    pub fn new() -> HistoricDetailQueryDto {
        HistoricDetailQueryDto {
            process_instance_id: None,
            process_instance_id_in: None,
            execution_id: None,
            task_id: None,
            activity_instance_id: None,
            case_instance_id: None,
            case_execution_id: None,
            variable_instance_id: None,
            variable_type_in: None,
            variable_name_like: None,
            tenant_id_in: None,
            without_tenant_id: None,
            user_operation_id: None,
            form_fields: None,
            variable_updates: None,
            exclude_task_details: None,
            initial: None,
            occurred_before: None,
            occurred_after: None,
            sorting: None,
        }
    }
}

