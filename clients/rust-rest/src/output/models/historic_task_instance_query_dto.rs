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

/// HistoricTaskInstanceQueryDto : A Historic Task instance query which defines a list of Historic Task instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct HistoricTaskInstanceQueryDto {
    /// Filter by task id.
    #[serde(rename = "taskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id: Option<Option<String>>,
    /// Filter by parent task id.
    #[serde(rename = "taskParentTaskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_parent_task_id: Option<Option<String>>,
    /// Filter by process instance id.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Filter by root process instance id.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
    /// Filter by process instance business key.
    #[serde(rename = "processInstanceBusinessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_business_key: Option<Option<String>>,
    /// Filter by process instances with one of the give business keys. The keys need to be in a comma-separated list.
    #[serde(rename = "processInstanceBusinessKeyIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_business_key_in: Option<Option<Vec<String>>>,
    /// Filter by  process instance business key that has the parameter value as a substring.
    #[serde(rename = "processInstanceBusinessKeyLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_business_key_like: Option<Option<String>>,
    /// Filter by the id of the execution that executed the task.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// Filter by process definition id.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Restrict to tasks that belong to a process definition with the given key.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Restrict to tasks that belong to a process definition with the given name.
    #[serde(rename = "processDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_name: Option<Option<String>>,
    /// Filter by case instance id.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// Filter by the id of the case execution that executed the task.
    #[serde(rename = "caseExecutionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_execution_id: Option<Option<String>>,
    /// Filter by case definition id.
    #[serde(rename = "caseDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_id: Option<Option<String>>,
    /// Restrict to tasks that belong to a case definition with the given key.
    #[serde(rename = "caseDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_key: Option<Option<String>>,
    /// Restrict to tasks that belong to a case definition with the given name.
    #[serde(rename = "caseDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_name: Option<Option<String>>,
    /// Only include tasks which belong to one of the passed  activity instance ids.
    #[serde(rename = "activityInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that have the given name.
    #[serde(rename = "taskName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_name: Option<Option<String>>,
    /// Restrict to tasks that have a name with the given parameter value as substring.
    #[serde(rename = "taskNameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_name_like: Option<Option<String>>,
    /// Restrict to tasks that have the given description.
    #[serde(rename = "taskDescription", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_description: Option<Option<String>>,
    /// Restrict to tasks that have a description that has the parameter value as a substring.
    #[serde(rename = "taskDescriptionLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_description_like: Option<Option<String>>,
    /// Restrict to tasks that have the given key.
    #[serde(rename = "taskDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_definition_key: Option<Option<String>>,
    /// Restrict to tasks that have one of the passed  task definition keys.
    #[serde(rename = "taskDefinitionKeyIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_definition_key_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that have the given delete reason.
    #[serde(rename = "taskDeleteReason", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_delete_reason: Option<Option<String>>,
    /// Restrict to tasks that have a delete reason that has the parameter value as a substring.
    #[serde(rename = "taskDeleteReasonLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_delete_reason_like: Option<Option<String>>,
    /// Restrict to tasks that the given user is assigned to.
    #[serde(rename = "taskAssignee", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_assignee: Option<Option<String>>,
    /// Restrict to tasks that are assigned to users with the parameter value as a substring.
    #[serde(rename = "taskAssigneeLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_assignee_like: Option<Option<String>>,
    /// Restrict to tasks that the given user owns.
    #[serde(rename = "taskOwner", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_owner: Option<Option<String>>,
    /// Restrict to tasks that are owned by users with the parameter value as a substring.
    #[serde(rename = "taskOwnerLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_owner_like: Option<Option<String>>,
    /// Restrict to tasks that have the given priority.
    #[serde(rename = "taskPriority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_priority: Option<Option<i32>>,
    /// If set to `true`, restricts the query to all tasks that are assigned.
    #[serde(rename = "assigned", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assigned: Option<Option<bool>>,
    /// If set to `true`, restricts the query to all tasks that are unassigned.
    #[serde(rename = "unassigned", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub unassigned: Option<Option<bool>>,
    /// Only include finished tasks. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "finished", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub finished: Option<Option<bool>>,
    /// Only include unfinished tasks. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "unfinished", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub unfinished: Option<Option<bool>>,
    /// Only include tasks of finished processes. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "processFinished", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_finished: Option<Option<bool>>,
    /// Only include tasks of unfinished processes. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "processUnfinished", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_unfinished: Option<Option<bool>>,
    /// Restrict to tasks that are due on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "taskDueDate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub task_due_date: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that are due before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "taskDueDateBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub task_due_date_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that are due after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "taskDueDateAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub task_due_date_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Only include tasks which have no due date. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTaskDueDate", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_task_due_date: Option<Option<bool>>,
    /// Restrict to tasks that have a followUp date on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "taskFollowUpDate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub task_follow_up_date: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that have a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "taskFollowUpDateBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub task_follow_up_date_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that have a followUp date after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "taskFollowUpDateAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub task_follow_up_date_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "startedBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub started_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "startedAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub started_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "finishedBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub finished_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "finishedAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub finished_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Filter by a  list of tenant ids. A task instance must have one of the given tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include historic task instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Only include tasks that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.   Valid operator values are: * `eq` - equal to; * `neq` - not equal to; * `gt` - greater than; * `gteq` - greater than or equal to; * `lt` - lower than; * `lteq` - lower than or equal to; * `like`.  `key` and `value` may not contain underscore or comma characters.
    #[serde(rename = "taskVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_variables: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// Only include tasks that belong to process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.   Valid operator values are: * `eq` - equal to; * `neq` - not equal to; * `gt` - greater than; * `gteq` - greater than or equal to; * `lt` - lower than; * `lteq` - lower than or equal to; * `like`; * `notLike`.  `key` and `value` may not contain underscore or comma characters.
    #[serde(rename = "processVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_variables: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// Match the variable name provided in `taskVariables` and `processVariables` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    #[serde(rename = "variableNamesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_names_ignore_case: Option<Option<bool>>,
    /// Match the variable value provided in `taskVariables` and `processVariables` case- insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    #[serde(rename = "variableValuesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_values_ignore_case: Option<Option<bool>>,
    /// Restrict to tasks with a historic identity link to the given user.
    #[serde(rename = "taskInvolvedUser", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_involved_user: Option<Option<String>>,
    /// Restrict to tasks with a historic identity link to the given group.
    #[serde(rename = "taskInvolvedGroup", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_involved_group: Option<Option<String>>,
    /// Restrict to tasks with a historic identity link to the given candidate user.
    #[serde(rename = "taskHadCandidateUser", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_had_candidate_user: Option<Option<String>>,
    /// Restrict to tasks with a historic identity link to the given candidate group.
    #[serde(rename = "taskHadCandidateGroup", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_had_candidate_group: Option<Option<String>>,
    /// Only include tasks which have a candidate group. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withCandidateGroups", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_candidate_groups: Option<Option<bool>>,
    /// Only include tasks which have no candidate group. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutCandidateGroups", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_candidate_groups: Option<Option<bool>>,
    /// A JSON array of nested historic task instance queries with OR semantics.  A task instance matches a nested query if it fulfills at least one of the query's predicates.  With multiple nested queries, a task instance must fulfill at least one predicate of each query ([Conjunctive Normal Form](https://en.wikipedia.org/wiki/Conjunctive_normal_form)).  All task instance query properties can be used except for: `sorting`, `withCandidateGroups`, ` withoutCandidateGroups`.  See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-engine-api/#or-queries) for more information about OR queries.
    #[serde(rename = "orQueries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub or_queries: Option<Option<Vec<models::HistoricTaskInstanceQueryDto>>>,
    /// An array of criteria to sort the result by. Each element of the array is                     an object that specifies one ordering. The position in the array                     identifies the rank of an ordering, i.e., whether it is primary, secondary,                     etc. Sorting has no effect for `count` endpoints
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::HistoricTaskInstanceQueryDtoSortingInner>>>,
}

impl HistoricTaskInstanceQueryDto {
    /// A Historic Task instance query which defines a list of Historic Task instances
    pub fn new() -> HistoricTaskInstanceQueryDto {
        HistoricTaskInstanceQueryDto {
            task_id: None,
            task_parent_task_id: None,
            process_instance_id: None,
            root_process_instance_id: None,
            process_instance_business_key: None,
            process_instance_business_key_in: None,
            process_instance_business_key_like: None,
            execution_id: None,
            process_definition_id: None,
            process_definition_key: None,
            process_definition_name: None,
            case_instance_id: None,
            case_execution_id: None,
            case_definition_id: None,
            case_definition_key: None,
            case_definition_name: None,
            activity_instance_id_in: None,
            task_name: None,
            task_name_like: None,
            task_description: None,
            task_description_like: None,
            task_definition_key: None,
            task_definition_key_in: None,
            task_delete_reason: None,
            task_delete_reason_like: None,
            task_assignee: None,
            task_assignee_like: None,
            task_owner: None,
            task_owner_like: None,
            task_priority: None,
            assigned: None,
            unassigned: None,
            finished: None,
            unfinished: None,
            process_finished: None,
            process_unfinished: None,
            task_due_date: None,
            task_due_date_before: None,
            task_due_date_after: None,
            without_task_due_date: None,
            task_follow_up_date: None,
            task_follow_up_date_before: None,
            task_follow_up_date_after: None,
            started_before: None,
            started_after: None,
            finished_before: None,
            finished_after: None,
            tenant_id_in: None,
            without_tenant_id: None,
            task_variables: None,
            process_variables: None,
            variable_names_ignore_case: None,
            variable_values_ignore_case: None,
            task_involved_user: None,
            task_involved_group: None,
            task_had_candidate_user: None,
            task_had_candidate_group: None,
            with_candidate_groups: None,
            without_candidate_groups: None,
            or_queries: None,
            sorting: None,
        }
    }
}

