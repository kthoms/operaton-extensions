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


use reqwest;
use serde::{Deserialize, Serialize, de::Error as _};
use crate::{apis::ResponseContent, models};
use super::{Error, configuration, ContentType};

/// struct for passing parameters to the method [`get_historic_task_instance_report`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricTaskInstanceReportParams {
    /// **Mandatory.** Specifies the kind of the report to execute. To retrieve a report about the duration of process instances the value must be set to `duration`. For a report of the completed tasks in a specific timespan the value must be set to `count`.
    pub report_type: Option<String>,
    /// When the report type is set to `duration`, this parameter is **mandatory**. Specifies the granularity of the report. Valid values are `month` and `quarter`.
    pub period_unit: Option<String>,
    /// Restrict to tasks that were completed before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub completed_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were completed after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub completed_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// When the report type is set to `count`, this parameter is **mandatory**. Groups the tasks report by a given criterion. Valid values are `taskName` and `processDefinition`.
    pub group_by: Option<String>
}

/// struct for passing parameters to the method [`get_historic_task_instances`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricTaskInstancesParams {
    /// Filter by task id.
    pub task_id: Option<String>,
    /// Filter by parent task id.
    pub task_parent_task_id: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by root process instance id.
    pub root_process_instance_id: Option<String>,
    /// Filter by process instance business key.
    pub process_instance_business_key: Option<String>,
    /// Filter by process instances with one of the give business keys. The keys need to be in a comma-separated list.
    pub process_instance_business_key_in: Option<String>,
    /// Filter by  process instance business key that has the parameter value as a substring.
    pub process_instance_business_key_like: Option<String>,
    /// Filter by the id of the execution that executed the task.
    pub execution_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given key.
    pub process_definition_key: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given name.
    pub process_definition_name: Option<String>,
    /// Filter by case instance id.
    pub case_instance_id: Option<String>,
    /// Filter by the id of the case execution that executed the task.
    pub case_execution_id: Option<String>,
    /// Filter by case definition id.
    pub case_definition_id: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given key.
    pub case_definition_key: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given name.
    pub case_definition_name: Option<String>,
    /// Only include tasks which belong to one of the passed comma-separated activity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Restrict to tasks that have the given name.
    pub task_name: Option<String>,
    /// Restrict to tasks that have a name with the given parameter value as substring.
    pub task_name_like: Option<String>,
    /// Restrict to tasks that have the given description.
    pub task_description: Option<String>,
    /// Restrict to tasks that have a description that has the parameter value as a substring.
    pub task_description_like: Option<String>,
    /// Restrict to tasks that have the given key.
    pub task_definition_key: Option<String>,
    /// Restrict to tasks that have one of the passed comma-separated task definition keys.
    pub task_definition_key_in: Option<String>,
    /// Restrict to tasks that have the given delete reason.
    pub task_delete_reason: Option<String>,
    /// Restrict to tasks that have a delete reason that has the parameter value as a substring.
    pub task_delete_reason_like: Option<String>,
    /// Restrict to tasks that the given user is assigned to.
    pub task_assignee: Option<String>,
    /// Restrict to tasks that are assigned to users with the parameter value as a substring.
    pub task_assignee_like: Option<String>,
    /// Restrict to tasks that the given user owns.
    pub task_owner: Option<String>,
    /// Restrict to tasks that are owned by users with the parameter value as a substring.
    pub task_owner_like: Option<String>,
    /// Restrict to tasks that have the given priority.
    pub task_priority: Option<i32>,
    /// If set to `true`, restricts the query to all tasks that are assigned.
    pub assigned: Option<bool>,
    /// If set to `true`, restricts the query to all tasks that are unassigned.
    pub unassigned: Option<bool>,
    /// Only include finished tasks. Value may only be `true`, as `false` is the default behavior.
    pub finished: Option<bool>,
    /// Only include unfinished tasks. Value may only be `true`, as `false` is the default behavior.
    pub unfinished: Option<bool>,
    /// Only include tasks of finished processes. Value may only be `true`, as `false` is the default behavior.
    pub process_finished: Option<bool>,
    /// Only include tasks of unfinished processes. Value may only be `true`, as `false` is the default behavior.
    pub process_unfinished: Option<bool>,
    /// Restrict to tasks that are due on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_due_date: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that are due before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_due_date_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that are due after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_due_date_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Only include tasks which have no due date. Value may only be `true`, as `false` is the default behavior.
    pub without_task_due_date: Option<bool>,
    /// Restrict to tasks that have a followUp date on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_follow_up_date: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that have a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_follow_up_date_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that have a followUp date after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_follow_up_date_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by a comma-separated list of tenant ids. A task instance must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic task instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include tasks that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.   Valid operator values are: * `eq` - equal to; * `neq` - not equal to; * `gt` - greater than; * `gteq` - greater than or equal to; * `lt` - lower than; * `lteq` - lower than or equal to; * `like`.  `key` and `value` may not contain underscore or comma characters.
    pub task_variables: Option<String>,
    /// Only include tasks that belong to process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.   Valid operator values are: * `eq` - equal to; * `neq` - not equal to; * `gt` - greater than; * `gteq` - greater than or equal to; * `lt` - lower than; * `lteq` - lower than or equal to; * `like`; * `notLike`.  `key` and `value` may not contain underscore or comma characters.
    pub process_variables: Option<String>,
    /// Match the variable name provided in `taskVariables` and `processVariables` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match the variable value provided in `taskVariables` and `processVariables` case- insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Restrict to tasks with a historic identity link to the given user.
    pub task_involved_user: Option<String>,
    /// Restrict to tasks with a historic identity link to the given group.
    pub task_involved_group: Option<String>,
    /// Restrict to tasks with a historic identity link to the given candidate user.
    pub task_had_candidate_user: Option<String>,
    /// Restrict to tasks with a historic identity link to the given candidate group.
    pub task_had_candidate_group: Option<String>,
    /// Only include tasks which have a candidate group. Value may only be `true`, as `false` is the default behavior.
    pub with_candidate_groups: Option<bool>,
    /// Only include tasks which have no candidate group. Value may only be `true`, as `false` is the default behavior.
    pub without_candidate_groups: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_historic_task_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct GetHistoricTaskInstancesCountParams {
    /// Filter by task id.
    pub task_id: Option<String>,
    /// Filter by parent task id.
    pub task_parent_task_id: Option<String>,
    /// Filter by process instance id.
    pub process_instance_id: Option<String>,
    /// Filter by root process instance id.
    pub root_process_instance_id: Option<String>,
    /// Filter by process instance business key.
    pub process_instance_business_key: Option<String>,
    /// Filter by process instances with one of the give business keys. The keys need to be in a comma-separated list.
    pub process_instance_business_key_in: Option<String>,
    /// Filter by  process instance business key that has the parameter value as a substring.
    pub process_instance_business_key_like: Option<String>,
    /// Filter by the id of the execution that executed the task.
    pub execution_id: Option<String>,
    /// Filter by process definition id.
    pub process_definition_id: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given key.
    pub process_definition_key: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given name.
    pub process_definition_name: Option<String>,
    /// Filter by case instance id.
    pub case_instance_id: Option<String>,
    /// Filter by the id of the case execution that executed the task.
    pub case_execution_id: Option<String>,
    /// Filter by case definition id.
    pub case_definition_id: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given key.
    pub case_definition_key: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given name.
    pub case_definition_name: Option<String>,
    /// Only include tasks which belong to one of the passed comma-separated activity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Restrict to tasks that have the given name.
    pub task_name: Option<String>,
    /// Restrict to tasks that have a name with the given parameter value as substring.
    pub task_name_like: Option<String>,
    /// Restrict to tasks that have the given description.
    pub task_description: Option<String>,
    /// Restrict to tasks that have a description that has the parameter value as a substring.
    pub task_description_like: Option<String>,
    /// Restrict to tasks that have the given key.
    pub task_definition_key: Option<String>,
    /// Restrict to tasks that have one of the passed comma-separated task definition keys.
    pub task_definition_key_in: Option<String>,
    /// Restrict to tasks that have the given delete reason.
    pub task_delete_reason: Option<String>,
    /// Restrict to tasks that have a delete reason that has the parameter value as a substring.
    pub task_delete_reason_like: Option<String>,
    /// Restrict to tasks that the given user is assigned to.
    pub task_assignee: Option<String>,
    /// Restrict to tasks that are assigned to users with the parameter value as a substring.
    pub task_assignee_like: Option<String>,
    /// Restrict to tasks that the given user owns.
    pub task_owner: Option<String>,
    /// Restrict to tasks that are owned by users with the parameter value as a substring.
    pub task_owner_like: Option<String>,
    /// Restrict to tasks that have the given priority.
    pub task_priority: Option<i32>,
    /// If set to `true`, restricts the query to all tasks that are assigned.
    pub assigned: Option<bool>,
    /// If set to `true`, restricts the query to all tasks that are unassigned.
    pub unassigned: Option<bool>,
    /// Only include finished tasks. Value may only be `true`, as `false` is the default behavior.
    pub finished: Option<bool>,
    /// Only include unfinished tasks. Value may only be `true`, as `false` is the default behavior.
    pub unfinished: Option<bool>,
    /// Only include tasks of finished processes. Value may only be `true`, as `false` is the default behavior.
    pub process_finished: Option<bool>,
    /// Only include tasks of unfinished processes. Value may only be `true`, as `false` is the default behavior.
    pub process_unfinished: Option<bool>,
    /// Restrict to tasks that are due on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_due_date: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that are due before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_due_date_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that are due after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_due_date_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Only include tasks which have no due date. Value may only be `true`, as `false` is the default behavior.
    pub without_task_due_date: Option<bool>,
    /// Restrict to tasks that have a followUp date on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_follow_up_date: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that have a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_follow_up_date_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that have a followUp date after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub task_follow_up_date_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were started before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were started after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub started_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were finished before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_before: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Restrict to tasks that were finished after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    pub finished_after: Option<chrono::DateTime<chrono::FixedOffset>>,
    /// Filter by a comma-separated list of tenant ids. A task instance must have one of the given tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include historic task instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Only include tasks that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.   Valid operator values are: * `eq` - equal to; * `neq` - not equal to; * `gt` - greater than; * `gteq` - greater than or equal to; * `lt` - lower than; * `lteq` - lower than or equal to; * `like`.  `key` and `value` may not contain underscore or comma characters.
    pub task_variables: Option<String>,
    /// Only include tasks that belong to process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. **Note:** Values are always treated as `String` objects on server side.   Valid operator values are: * `eq` - equal to; * `neq` - not equal to; * `gt` - greater than; * `gteq` - greater than or equal to; * `lt` - lower than; * `lteq` - lower than or equal to; * `like`; * `notLike`.  `key` and `value` may not contain underscore or comma characters.
    pub process_variables: Option<String>,
    /// Match the variable name provided in `taskVariables` and `processVariables` case- insensitively. If set to `true` **variableName** and **variablename** are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match the variable value provided in `taskVariables` and `processVariables` case- insensitively. If set to `true` **variableValue** and **variablevalue** are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Restrict to tasks with a historic identity link to the given user.
    pub task_involved_user: Option<String>,
    /// Restrict to tasks with a historic identity link to the given group.
    pub task_involved_group: Option<String>,
    /// Restrict to tasks with a historic identity link to the given candidate user.
    pub task_had_candidate_user: Option<String>,
    /// Restrict to tasks with a historic identity link to the given candidate group.
    pub task_had_candidate_group: Option<String>,
    /// Only include tasks which have a candidate group. Value may only be `true`, as `false` is the default behavior.
    pub with_candidate_groups: Option<bool>,
    /// Only include tasks which have no candidate group. Value may only be `true`, as `false` is the default behavior.
    pub without_candidate_groups: Option<bool>
}

/// struct for passing parameters to the method [`query_historic_task_instances`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricTaskInstancesParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub historic_task_instance_query_dto: Option<models::HistoricTaskInstanceQueryDto>
}

/// struct for passing parameters to the method [`query_historic_task_instances_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryHistoricTaskInstancesCountParams {
    pub historic_task_instance_query_dto: Option<models::HistoricTaskInstanceQueryDto>
}


/// struct for typed errors of method [`get_historic_task_instance_report`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricTaskInstanceReportError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_task_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricTaskInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_historic_task_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetHistoricTaskInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_task_instances`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricTaskInstancesError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_historic_task_instances_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryHistoricTaskInstancesCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves a report of completed tasks. When the report type is set to `count`, the report contains a list of completed task counts where an entry contains the task name, the definition key of the task, the process definition id, the process definition key, the process definition name and the count of how many tasks were completed for the specified key in a given period. When the report type is set to `duration`, the report contains a minimum, maximum and average duration value of all completed task instances in a given period.
pub async fn get_historic_task_instance_report(configuration: &configuration::Configuration, params: GetHistoricTaskInstanceReportParams) -> Result<Vec<models::HistoricTaskInstanceReportResultDto>, Error<GetHistoricTaskInstanceReportError>> {

    let uri_str = format!("{}/history/task/report", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.report_type {
        req_builder = req_builder.query(&[("reportType", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.period_unit {
        req_builder = req_builder.query(&[("periodUnit", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.completed_before {
        req_builder = req_builder.query(&[("completedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.completed_after {
        req_builder = req_builder.query(&[("completedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.group_by {
        req_builder = req_builder.query(&[("groupBy", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceReportResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceReportResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic tasks that fulfill the given parameters. The size of the result set can be retrieved by using the [Get Task Count](#tag/Historic-Task-Instance/operation/getHistoricTaskInstancesCount) method.
pub async fn get_historic_task_instances(configuration: &configuration::Configuration, params: GetHistoricTaskInstancesParams) -> Result<Vec<models::HistoricTaskInstanceDto>, Error<GetHistoricTaskInstancesError>> {

    let uri_str = format!("{}/history/task", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_parent_task_id {
        req_builder = req_builder.query(&[("taskParentTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_name {
        req_builder = req_builder.query(&[("caseDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_name {
        req_builder = req_builder.query(&[("taskName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_name_like {
        req_builder = req_builder.query(&[("taskNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_description {
        req_builder = req_builder.query(&[("taskDescription", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_description_like {
        req_builder = req_builder.query(&[("taskDescriptionLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key {
        req_builder = req_builder.query(&[("taskDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_delete_reason {
        req_builder = req_builder.query(&[("taskDeleteReason", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_delete_reason_like {
        req_builder = req_builder.query(&[("taskDeleteReasonLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_assignee {
        req_builder = req_builder.query(&[("taskAssignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_assignee_like {
        req_builder = req_builder.query(&[("taskAssigneeLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_owner {
        req_builder = req_builder.query(&[("taskOwner", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_owner_like {
        req_builder = req_builder.query(&[("taskOwnerLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_priority {
        req_builder = req_builder.query(&[("taskPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assigned {
        req_builder = req_builder.query(&[("assigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unassigned {
        req_builder = req_builder.query(&[("unassigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_finished {
        req_builder = req_builder.query(&[("processFinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_unfinished {
        req_builder = req_builder.query(&[("processUnfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_due_date {
        req_builder = req_builder.query(&[("taskDueDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_due_date_before {
        req_builder = req_builder.query(&[("taskDueDateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_due_date_after {
        req_builder = req_builder.query(&[("taskDueDateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.without_task_due_date {
        req_builder = req_builder.query(&[("withoutTaskDueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_follow_up_date {
        req_builder = req_builder.query(&[("taskFollowUpDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_follow_up_date_before {
        req_builder = req_builder.query(&[("taskFollowUpDateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_follow_up_date_after {
        req_builder = req_builder.query(&[("taskFollowUpDateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_before {
        req_builder = req_builder.query(&[("finishedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_after {
        req_builder = req_builder.query(&[("finishedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_variables {
        req_builder = req_builder.query(&[("taskVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_involved_user {
        req_builder = req_builder.query(&[("taskInvolvedUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_involved_group {
        req_builder = req_builder.query(&[("taskInvolvedGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_had_candidate_user {
        req_builder = req_builder.query(&[("taskHadCandidateUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_had_candidate_group {
        req_builder = req_builder.query(&[("taskHadCandidateGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_candidate_groups {
        req_builder = req_builder.query(&[("withCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_candidate_groups {
        req_builder = req_builder.query(&[("withoutCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sort_by {
        req_builder = req_builder.query(&[("sortBy", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.sort_order {
        req_builder = req_builder.query(&[("sortOrder", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic tasks that fulfill the given parameters. Takes the same parameters as the [Get Tasks (Historic)](#tag/Historic-Task-Instance/operation/getHistoricTaskInstances) method.
pub async fn get_historic_task_instances_count(configuration: &configuration::Configuration, params: GetHistoricTaskInstancesCountParams) -> Result<models::CountResultDto, Error<GetHistoricTaskInstancesCountError>> {

    let uri_str = format!("{}/history/task/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_parent_task_id {
        req_builder = req_builder.query(&[("taskParentTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.root_process_instance_id {
        req_builder = req_builder.query(&[("rootProcessInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_id {
        req_builder = req_builder.query(&[("caseDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_key {
        req_builder = req_builder.query(&[("caseDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_definition_name {
        req_builder = req_builder.query(&[("caseDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_name {
        req_builder = req_builder.query(&[("taskName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_name_like {
        req_builder = req_builder.query(&[("taskNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_description {
        req_builder = req_builder.query(&[("taskDescription", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_description_like {
        req_builder = req_builder.query(&[("taskDescriptionLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key {
        req_builder = req_builder.query(&[("taskDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_delete_reason {
        req_builder = req_builder.query(&[("taskDeleteReason", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_delete_reason_like {
        req_builder = req_builder.query(&[("taskDeleteReasonLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_assignee {
        req_builder = req_builder.query(&[("taskAssignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_assignee_like {
        req_builder = req_builder.query(&[("taskAssigneeLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_owner {
        req_builder = req_builder.query(&[("taskOwner", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_owner_like {
        req_builder = req_builder.query(&[("taskOwnerLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_priority {
        req_builder = req_builder.query(&[("taskPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assigned {
        req_builder = req_builder.query(&[("assigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unassigned {
        req_builder = req_builder.query(&[("unassigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.finished {
        req_builder = req_builder.query(&[("finished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unfinished {
        req_builder = req_builder.query(&[("unfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_finished {
        req_builder = req_builder.query(&[("processFinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_unfinished {
        req_builder = req_builder.query(&[("processUnfinished", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_due_date {
        req_builder = req_builder.query(&[("taskDueDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_due_date_before {
        req_builder = req_builder.query(&[("taskDueDateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_due_date_after {
        req_builder = req_builder.query(&[("taskDueDateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.without_task_due_date {
        req_builder = req_builder.query(&[("withoutTaskDueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_follow_up_date {
        req_builder = req_builder.query(&[("taskFollowUpDate", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_follow_up_date_before {
        req_builder = req_builder.query(&[("taskFollowUpDateBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.task_follow_up_date_after {
        req_builder = req_builder.query(&[("taskFollowUpDateAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_before {
        req_builder = req_builder.query(&[("startedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.started_after {
        req_builder = req_builder.query(&[("startedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_before {
        req_builder = req_builder.query(&[("finishedBefore", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.finished_after {
        req_builder = req_builder.query(&[("finishedAfter", &crate::dates::format_date(param_value)?)]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_variables {
        req_builder = req_builder.query(&[("taskVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_involved_user {
        req_builder = req_builder.query(&[("taskInvolvedUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_involved_group {
        req_builder = req_builder.query(&[("taskInvolvedGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_had_candidate_user {
        req_builder = req_builder.query(&[("taskHadCandidateUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_had_candidate_group {
        req_builder = req_builder.query(&[("taskHadCandidateGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_candidate_groups {
        req_builder = req_builder.query(&[("withCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_candidate_groups {
        req_builder = req_builder.query(&[("withoutCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for historic tasks that fulfill the given parameters. This method is slightly more powerful than the [Get Tasks (Historic)](#tag/Historic-Task-Instance/operation/getHistoricTaskInstances) method because it allows filtering by multiple process or task variables of types `String`, `Number` or `Boolean`. The size of the result set can be retrieved by using the [Get Task Count (POST)](#tag/Historic-Task-Instance/operation/queryHistoricTaskInstancesCount) method.
pub async fn query_historic_task_instances(configuration: &configuration::Configuration, params: QueryHistoricTaskInstancesParams) -> Result<Vec<models::HistoricTaskInstanceDto>, Error<QueryHistoricTaskInstancesError>> {

    let uri_str = format!("{}/history/task", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref param_value) = params.first_result {
        req_builder = req_builder.query(&[("firstResult", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_results {
        req_builder = req_builder.query(&[("maxResults", &param_value.to_string())]);
    }
    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_task_instance_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricTaskInstanceDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for the number of historic tasks that fulfill the given parameters. Takes the same parameters as the [Get Tasks (Historic)](#tag/Historic-Task-Instance/operation/getHistoricTaskInstances) method. Corresponds to the size of the result set of the [Get Tasks (Historic) (POST)](#tag/Historic-Task-Instance/operation/queryHistoricTaskInstances) method and takes the same parameters.
pub async fn query_historic_task_instances_count(configuration: &configuration::Configuration, params: QueryHistoricTaskInstancesCountParams) -> Result<models::CountResultDto, Error<QueryHistoricTaskInstancesCountError>> {

    let uri_str = format!("{}/history/task/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.historic_task_instance_query_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();
    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("application/octet-stream");
    let content_type = super::ContentType::from(content_type);

    if !status.is_client_error() && !status.is_server_error() {
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::CountResultDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::CountResultDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for GetHistoricTaskInstanceReportError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricTaskInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetHistoricTaskInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricTaskInstancesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryHistoricTaskInstancesCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
