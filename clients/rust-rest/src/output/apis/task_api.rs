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

/// struct for passing parameters to the method [`claim`]
#[derive(Clone, Debug)]
pub struct ClaimParams {
    /// The id of the task to claim.
    pub id: String,
    /// Provide the id of the user that claims the task.
    pub user_id_dto: Option<models::UserIdDto>
}

impl ClaimParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, user_id_dto: None }
    }
}

/// struct for passing parameters to the method [`complete`]
#[derive(Clone, Debug)]
pub struct CompleteParams {
    /// The id of the task to complete.
    pub id: String,
    pub complete_task_dto: Option<models::CompleteTaskDto>
}

impl CompleteParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, complete_task_dto: None }
    }
}

/// struct for passing parameters to the method [`create_task`]
#[derive(Clone, Debug, Default)]
pub struct CreateTaskParams {
    pub task_dto: Option<models::TaskDto>
}

/// struct for passing parameters to the method [`delegate_task`]
#[derive(Clone, Debug)]
pub struct DelegateTaskParams {
    /// The id of the task to delegate.
    pub id: String,
    /// Provide the id of the user that the task should be delegated to.
    pub user_id_dto: Option<models::UserIdDto>
}

impl DelegateTaskParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, user_id_dto: None }
    }
}

/// struct for passing parameters to the method [`delete_task`]
#[derive(Clone, Debug)]
pub struct DeleteTaskParams {
    /// The id of the task to be removed.
    pub id: String
}

impl DeleteTaskParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_deployed_form`]
#[derive(Clone, Debug)]
pub struct GetDeployedFormParams {
    /// The id of the task to get the deployed form for.
    pub id: String
}

impl GetDeployedFormParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_form`]
#[derive(Clone, Debug)]
pub struct GetFormParams {
    /// The id of the task to retrieve the form for.
    pub id: String
}

impl GetFormParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_form_variables`]
#[derive(Clone, Debug)]
pub struct GetFormVariablesParams {
    /// The id of the task to retrieve the variables for.
    pub id: String,
    /// A comma-separated list of variable names. Allows restricting the list of requested variables to the variable names in the list. It is best practice to restrict the list of variables to the variables actually required by the form in order to minimize fetching of data. If the query parameter is ommitted all variables are fetched. If the query parameter contains non-existent variable names, the variable names are ignored.
    pub variable_names: Option<String>,
    /// Determines whether serializable variable values (typically variables that store custom Java objects) should be deserialized on server side (default true).  If set to true, a serializable variable will be deserialized on server side and transformed to JSON using [Jackson's](https://github.com/FasterXML/jackson) POJO/bean property introspection feature. Note that this requires the Java classes of the variable value to be on the REST API's classpath.  If set to false, a serializable variable will be returned in its serialized format. For example, a variable that is serialized as XML will be returned as a JSON string containing XML.  Note: While true is the default value for reasons of backward compatibility, we recommend setting this parameter to false when developing web applications that are independent of the Java process applications deployed to the engine.
    pub deserialize_values: Option<bool>
}

impl GetFormVariablesParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, variable_names: None, deserialize_values: None }
    }
}

/// struct for passing parameters to the method [`get_rendered_form`]
#[derive(Clone, Debug)]
pub struct GetRenderedFormParams {
    /// The id of the task to get the rendered form for.
    pub id: String
}

impl GetRenderedFormParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_task`]
#[derive(Clone, Debug)]
pub struct GetTaskParams {
    /// The id of the task to be retrieved.
    pub id: String
}

impl GetTaskParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`get_tasks`]
#[derive(Clone, Debug, Default)]
pub struct GetTasksParams {
    /// Restrict to task with the given id.
    pub task_id: Option<String>,
    /// Restrict to tasks with any of the given ids.
    pub task_id_in: Option<String>,
    /// Restrict to tasks that belong to process instances with the given id.
    pub process_instance_id: Option<String>,
    /// Restrict to tasks that belong to process instances with the given ids.
    pub process_instance_id_in: Option<String>,
    /// Restrict to tasks that belong to process instances with the given business key.
    pub process_instance_business_key: Option<String>,
    /// Restrict to tasks that belong to process instances with the given business key which is described by an expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub process_instance_business_key_expression: Option<String>,
    /// Restrict to tasks that belong to process instances with one of the give business keys. The keys need to be in a comma-separated list.
    pub process_instance_business_key_in: Option<String>,
    /// Restrict to tasks that have a process instance business key that has the parameter value as a substring.
    pub process_instance_business_key_like: Option<String>,
    /// Restrict to tasks that have a process instance business key that has the parameter value as a substring and is described by an expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub process_instance_business_key_like_expression: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given id.
    pub process_definition_id: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given key.
    pub process_definition_key: Option<String>,
    /// Restrict to tasks that belong to a process definition with one of the given keys. The keys need to be in a comma-separated list.
    pub process_definition_key_in: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given name.
    pub process_definition_name: Option<String>,
    /// Restrict to tasks that have a process definition name that has the parameter value as a substring.
    pub process_definition_name_like: Option<String>,
    /// Restrict to tasks that belong to an execution with the given id.
    pub execution_id: Option<String>,
    /// Restrict to tasks that belong to case instances with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_instance_id: Option<String>,
    /// Restrict to tasks that belong to case instances with the given business key. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_instance_business_key: Option<String>,
    /// Restrict to tasks that have a case instance business key that has the parameter value as a substring.
    pub case_instance_business_key_like: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_definition_id: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given key. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_definition_key: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given name.
    pub case_definition_name: Option<String>,
    /// Restrict to tasks that have a case definition name that has the parameter value as a substring.
    pub case_definition_name_like: Option<String>,
    /// Restrict to tasks that belong to a case execution with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_execution_id: Option<String>,
    /// Only include tasks which belong to one of the passed and comma-separated activity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Only include tasks which belong to one of the passed and comma-separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include tasks which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Restrict to tasks that the given user is assigned to.
    pub assignee: Option<String>,
    /// Restrict to tasks that the user described by the given expression is assigned to. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub assignee_expression: Option<String>,
    /// Restrict to tasks that have an assignee that has the parameter value as a substring.
    pub assignee_like: Option<String>,
    /// Restrict to tasks that have an assignee that has the parameter value described by the given expression as a substring. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub assignee_like_expression: Option<String>,
    /// Only include tasks which are assigned to one of the passed and comma-separated user ids.
    pub assignee_in: Option<String>,
    /// Only include tasks which are not assigned to one of the passed and comma-separated user ids.
    pub assignee_not_in: Option<String>,
    /// Restrict to tasks that the given user owns.
    pub owner: Option<String>,
    /// Restrict to tasks that the user described by the given expression owns. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub owner_expression: Option<String>,
    /// Only include tasks that are offered to the given group.
    pub candidate_group: Option<String>,
    /// Only include tasks that are offered to groups that have the parameter value as a substring.
    pub candidate_group_like: Option<String>,
    /// Only include tasks that are offered to the group described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub candidate_group_expression: Option<String>,
    /// Only include tasks that are offered to the given user or to one of his groups.
    pub candidate_user: Option<String>,
    /// Only include tasks that are offered to the user described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub candidate_user_expression: Option<String>,
    /// Also include tasks that are assigned to users in candidate queries. Default is to only include tasks that are not assigned to any user if you query by candidate user or group(s).
    pub include_assigned_tasks: Option<bool>,
    /// Only include tasks that the given user is involved in. A user is involved in a task if an identity link exists between task and user (e.g., the user is the assignee).
    pub involved_user: Option<String>,
    /// Only include tasks that the user described by the given expression is involved in. A user is involved in a task if an identity link exists between task and user (e.g., the user is the assignee). See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub involved_user_expression: Option<String>,
    /// If set to `true`, restricts the query to all tasks that are assigned.
    pub assigned: Option<bool>,
    /// If set to `true`, restricts the query to all tasks that are unassigned.
    pub unassigned: Option<bool>,
    /// Restrict to tasks that have the given key.
    pub task_definition_key: Option<String>,
    /// Restrict to tasks that have one of the given keys. The keys need to be in a comma-separated list.
    pub task_definition_key_in: Option<String>,
    /// Exclude instances by a list of task definition keys. The keys need to be in a comma-separated list.
    pub task_definition_key_not_in: Option<String>,
    /// Restrict to tasks that have a key that has the parameter value as a substring.
    pub task_definition_key_like: Option<String>,
    /// Restrict to tasks that have the given name.
    pub name: Option<String>,
    /// Restrict to tasks that do not have the given name.
    pub name_not_equal: Option<String>,
    /// Restrict to tasks that have a name with the given parameter value as substring.
    pub name_like: Option<String>,
    /// Restrict to tasks that do not have a name with the given parameter value as substring.
    pub name_not_like: Option<String>,
    /// Restrict to tasks that have the given description.
    pub description: Option<String>,
    /// Restrict to tasks that have a description that has the parameter value as a substring.
    pub description_like: Option<String>,
    /// Restrict to tasks that have the given priority.
    pub priority: Option<i32>,
    /// Restrict to tasks that have a lower or equal priority.
    pub max_priority: Option<i32>,
    /// Restrict to tasks that have a higher or equal priority.
    pub min_priority: Option<i32>,
    /// Restrict to tasks that are due on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.546+0200`.
    pub due_date: Option<String>,
    /// Restrict to tasks that are due on the date described by the given expression. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub due_date_expression: Option<String>,
    /// Restrict to tasks that are due after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.435+0200`.
    pub due_after: Option<String>,
    /// Restrict to tasks that are due after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub due_after_expression: Option<String>,
    /// Restrict to tasks that are due before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.243+0200`.
    pub due_before: Option<String>,
    /// Restrict to tasks that are due before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub due_before_expression: Option<String>,
    /// Only include tasks which have no due date. Value may only be `true`, as `false` is the default behavior.
    pub without_due_date: Option<bool>,
    /// Restrict to tasks that have a followUp date on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.342+0200`.
    pub follow_up_date: Option<String>,
    /// Restrict to tasks that have a followUp date on the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub follow_up_date_expression: Option<String>,
    /// Restrict to tasks that have a followUp date after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.542+0200`.
    pub follow_up_after: Option<String>,
    /// Restrict to tasks that have a followUp date after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub follow_up_after_expression: Option<String>,
    /// Restrict to tasks that have a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.234+0200`.
    pub follow_up_before: Option<String>,
    /// Restrict to tasks that have a followUp date before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub follow_up_before_expression: Option<String>,
    /// Restrict to tasks that have no followUp date or a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.432+0200`. The typical use case is to query all `active` tasks for a user for a given date.
    pub follow_up_before_or_not_existent: Option<String>,
    /// Restrict to tasks that have no followUp date or a followUp date before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub follow_up_before_or_not_existent_expression: Option<String>,
    /// Restrict to tasks that were created on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.324+0200`.
    pub created_on: Option<String>,
    /// Restrict to tasks that were created on the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub created_on_expression: Option<String>,
    /// Restrict to tasks that were created after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.342+0200`.
    pub created_after: Option<String>,
    /// Restrict to tasks that were created after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub created_after_expression: Option<String>,
    /// Restrict to tasks that were created before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.332+0200`.
    pub created_before: Option<String>,
    /// Restrict to tasks that were created before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub created_before_expression: Option<String>,
    /// Restrict to tasks that were updated after the given date. Every action that fires a [task update event](https://docs.operaton.org/docs/documentation/user-guide/process-engine/delegation-code/#task-listener-event-lifecycle) is considered as updating the task. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.332+0200`.
    pub updated_after: Option<String>,
    /// Restrict to tasks that were updated after the date described by the given expression. Every action that fires a [task update event](https://docs.operaton.org/docs/documentation/user-guide/process-engine/delegation-code/#task-listener-event-lifecycle) is considered as updating the task. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub updated_after_expression: Option<String>,
    /// Restrict to tasks that are in the given delegation state. Valid values are `PENDING` and `RESOLVED`.
    pub delegation_state: Option<String>,
    /// Restrict to tasks that are offered to any of the given candidate groups. Takes a comma-separated list of group names, so for example `developers,support,sales`.
    pub candidate_groups: Option<String>,
    /// Restrict to tasks that are offered to any of the candidate groups described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to `java.util.List` of Strings.
    pub candidate_groups_expression: Option<String>,
    /// Only include tasks which have a candidate group. Value may only be `true`, as `false` is the default behavior.
    pub with_candidate_groups: Option<bool>,
    /// Only include tasks which have no candidate group. Value may only be `true`, as `false` is the default behavior.
    pub without_candidate_groups: Option<bool>,
    /// Only include tasks which have a candidate user. Value may only be `true`, as `false` is the default behavior.
    pub with_candidate_users: Option<bool>,
    /// Only include tasks which have no candidate users. Value may only be `true`, as `false` is the default behavior.
    pub without_candidate_users: Option<bool>,
    /// Only include active tasks. Value may only be `true`, as `false` is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended tasks. Value may only be `true`, as `false` is the default behavior.
    pub suspended: Option<bool>,
    /// Only include tasks that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    pub task_variables: Option<String>,
    /// Only include tasks that belong to process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`; `notLike`. `key` and `value` may not contain underscore or comma characters.
    pub process_variables: Option<String>,
    /// Only include tasks that belong to case instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    pub case_instance_variables: Option<String>,
    /// Match all variable names in this query case-insensitively. If set `variableName` and `variablename` are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values in this query case-insensitively. If set `variableValue` and `variablevalue` are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Restrict query to all tasks that are sub tasks of the given task. Takes a task id.
    pub parent_task_id: Option<String>,
    /// Check if task has attachments and/or comments. Value may only be `true`, as `false` is the default behavior. Adding the filter will do additional attachment and comments queries to the database, it might slow down the query in case of tables having high volume of data. This param is not considered for count queries
    pub with_comment_attachment_info: Option<bool>,
    /// Indicates if all the variables visible from task should be retrieved. A variable is visible from the task if it is a local task variable or declared in a parent scope of the task. Value may only be `true`, as `false` is the default behavior.
    pub with_task_variables_in_return: Option<bool>,
    /// Indicates if all the local variables visible from task should be retrieved. Value may only be `true`, as `false` is the default behavior.
    pub with_task_local_variables_in_return: Option<bool>,
    /// Sort the results lexicographically by a given criterion. Must be used in conjunction with the sortOrder parameter.
    pub sort_by: Option<String>,
    /// Sort the results in a given order. Values may be asc for ascending order or desc for descending order. Must be used in conjunction with the sortBy parameter.
    pub sort_order: Option<String>,
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>
}

/// struct for passing parameters to the method [`get_tasks_count`]
#[derive(Clone, Debug, Default)]
pub struct GetTasksCountParams {
    /// Restrict to task with the given id.
    pub task_id: Option<String>,
    /// Restrict to tasks with any of the given ids.
    pub task_id_in: Option<String>,
    /// Restrict to tasks that belong to process instances with the given id.
    pub process_instance_id: Option<String>,
    /// Restrict to tasks that belong to process instances with the given ids.
    pub process_instance_id_in: Option<String>,
    /// Restrict to tasks that belong to process instances with the given business key.
    pub process_instance_business_key: Option<String>,
    /// Restrict to tasks that belong to process instances with the given business key which is described by an expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub process_instance_business_key_expression: Option<String>,
    /// Restrict to tasks that belong to process instances with one of the give business keys. The keys need to be in a comma-separated list.
    pub process_instance_business_key_in: Option<String>,
    /// Restrict to tasks that have a process instance business key that has the parameter value as a substring.
    pub process_instance_business_key_like: Option<String>,
    /// Restrict to tasks that have a process instance business key that has the parameter value as a substring and is described by an expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub process_instance_business_key_like_expression: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given id.
    pub process_definition_id: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given key.
    pub process_definition_key: Option<String>,
    /// Restrict to tasks that belong to a process definition with one of the given keys. The keys need to be in a comma-separated list.
    pub process_definition_key_in: Option<String>,
    /// Restrict to tasks that belong to a process definition with the given name.
    pub process_definition_name: Option<String>,
    /// Restrict to tasks that have a process definition name that has the parameter value as a substring.
    pub process_definition_name_like: Option<String>,
    /// Restrict to tasks that belong to an execution with the given id.
    pub execution_id: Option<String>,
    /// Restrict to tasks that belong to case instances with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_instance_id: Option<String>,
    /// Restrict to tasks that belong to case instances with the given business key. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_instance_business_key: Option<String>,
    /// Restrict to tasks that have a case instance business key that has the parameter value as a substring.
    pub case_instance_business_key_like: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_definition_id: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given key. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_definition_key: Option<String>,
    /// Restrict to tasks that belong to a case definition with the given name.
    pub case_definition_name: Option<String>,
    /// Restrict to tasks that have a case definition name that has the parameter value as a substring.
    pub case_definition_name_like: Option<String>,
    /// Restrict to tasks that belong to a case execution with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    pub case_execution_id: Option<String>,
    /// Only include tasks which belong to one of the passed and comma-separated activity instance ids.
    pub activity_instance_id_in: Option<String>,
    /// Only include tasks which belong to one of the passed and comma-separated tenant ids.
    pub tenant_id_in: Option<String>,
    /// Only include tasks which belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    pub without_tenant_id: Option<bool>,
    /// Restrict to tasks that the given user is assigned to.
    pub assignee: Option<String>,
    /// Restrict to tasks that the user described by the given expression is assigned to. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub assignee_expression: Option<String>,
    /// Restrict to tasks that have an assignee that has the parameter value as a substring.
    pub assignee_like: Option<String>,
    /// Restrict to tasks that have an assignee that has the parameter value described by the given expression as a substring. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub assignee_like_expression: Option<String>,
    /// Only include tasks which are assigned to one of the passed and comma-separated user ids.
    pub assignee_in: Option<String>,
    /// Only include tasks which are not assigned to one of the passed and comma-separated user ids.
    pub assignee_not_in: Option<String>,
    /// Restrict to tasks that the given user owns.
    pub owner: Option<String>,
    /// Restrict to tasks that the user described by the given expression owns. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub owner_expression: Option<String>,
    /// Only include tasks that are offered to the given group.
    pub candidate_group: Option<String>,
    /// Only include tasks that are offered to groups that have the parameter value as a substring.
    pub candidate_group_like: Option<String>,
    /// Only include tasks that are offered to the group described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub candidate_group_expression: Option<String>,
    /// Only include tasks that are offered to the given user or to one of his groups.
    pub candidate_user: Option<String>,
    /// Only include tasks that are offered to the user described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub candidate_user_expression: Option<String>,
    /// Also include tasks that are assigned to users in candidate queries. Default is to only include tasks that are not assigned to any user if you query by candidate user or group(s).
    pub include_assigned_tasks: Option<bool>,
    /// Only include tasks that the given user is involved in. A user is involved in a task if an identity link exists between task and user (e.g., the user is the assignee).
    pub involved_user: Option<String>,
    /// Only include tasks that the user described by the given expression is involved in. A user is involved in a task if an identity link exists between task and user (e.g., the user is the assignee). See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    pub involved_user_expression: Option<String>,
    /// If set to `true`, restricts the query to all tasks that are assigned.
    pub assigned: Option<bool>,
    /// If set to `true`, restricts the query to all tasks that are unassigned.
    pub unassigned: Option<bool>,
    /// Restrict to tasks that have the given key.
    pub task_definition_key: Option<String>,
    /// Restrict to tasks that have one of the given keys. The keys need to be in a comma-separated list.
    pub task_definition_key_in: Option<String>,
    /// Exclude instances by a list of task definition keys. The keys need to be in a comma-separated list.
    pub task_definition_key_not_in: Option<String>,
    /// Restrict to tasks that have a key that has the parameter value as a substring.
    pub task_definition_key_like: Option<String>,
    /// Restrict to tasks that have the given name.
    pub name: Option<String>,
    /// Restrict to tasks that do not have the given name.
    pub name_not_equal: Option<String>,
    /// Restrict to tasks that have a name with the given parameter value as substring.
    pub name_like: Option<String>,
    /// Restrict to tasks that do not have a name with the given parameter value as substring.
    pub name_not_like: Option<String>,
    /// Restrict to tasks that have the given description.
    pub description: Option<String>,
    /// Restrict to tasks that have a description that has the parameter value as a substring.
    pub description_like: Option<String>,
    /// Restrict to tasks that have the given priority.
    pub priority: Option<i32>,
    /// Restrict to tasks that have a lower or equal priority.
    pub max_priority: Option<i32>,
    /// Restrict to tasks that have a higher or equal priority.
    pub min_priority: Option<i32>,
    /// Restrict to tasks that are due on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.546+0200`.
    pub due_date: Option<String>,
    /// Restrict to tasks that are due on the date described by the given expression. See the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub due_date_expression: Option<String>,
    /// Restrict to tasks that are due after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.435+0200`.
    pub due_after: Option<String>,
    /// Restrict to tasks that are due after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub due_after_expression: Option<String>,
    /// Restrict to tasks that are due before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.243+0200`.
    pub due_before: Option<String>,
    /// Restrict to tasks that are due before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub due_before_expression: Option<String>,
    /// Only include tasks which have no due date. Value may only be `true`, as `false` is the default behavior.
    pub without_due_date: Option<bool>,
    /// Restrict to tasks that have a followUp date on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.342+0200`.
    pub follow_up_date: Option<String>,
    /// Restrict to tasks that have a followUp date on the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub follow_up_date_expression: Option<String>,
    /// Restrict to tasks that have a followUp date after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.542+0200`.
    pub follow_up_after: Option<String>,
    /// Restrict to tasks that have a followUp date after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub follow_up_after_expression: Option<String>,
    /// Restrict to tasks that have a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.234+0200`.
    pub follow_up_before: Option<String>,
    /// Restrict to tasks that have a followUp date before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub follow_up_before_expression: Option<String>,
    /// Restrict to tasks that have no followUp date or a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.432+0200`. The typical use case is to query all `active` tasks for a user for a given date.
    pub follow_up_before_or_not_existent: Option<String>,
    /// Restrict to tasks that have no followUp date or a followUp date before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub follow_up_before_or_not_existent_expression: Option<String>,
    /// Restrict to tasks that were created on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.324+0200`.
    pub created_on: Option<String>,
    /// Restrict to tasks that were created on the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub created_on_expression: Option<String>,
    /// Restrict to tasks that were created after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.342+0200`.
    pub created_after: Option<String>,
    /// Restrict to tasks that were created after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub created_after_expression: Option<String>,
    /// Restrict to tasks that were created before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.332+0200`.
    pub created_before: Option<String>,
    /// Restrict to tasks that were created before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub created_before_expression: Option<String>,
    /// Restrict to tasks that were updated after the given date. Every action that fires a [task update event](https://docs.operaton.org/docs/documentation/user-guide/process-engine/delegation-code/#task-listener-event-lifecycle) is considered as updating the task. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.332+0200`.
    pub updated_after: Option<String>,
    /// Restrict to tasks that were updated after the date described by the given expression. Every action that fires a [task update event](https://docs.operaton.org/docs/documentation/user-guide/process-engine/delegation-code/#task-listener-event-lifecycle) is considered as updating the task. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    pub updated_after_expression: Option<String>,
    /// Restrict to tasks that are in the given delegation state. Valid values are `PENDING` and `RESOLVED`.
    pub delegation_state: Option<String>,
    /// Restrict to tasks that are offered to any of the given candidate groups. Takes a comma-separated list of group names, so for example `developers,support,sales`.
    pub candidate_groups: Option<String>,
    /// Restrict to tasks that are offered to any of the candidate groups described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to `java.util.List` of Strings.
    pub candidate_groups_expression: Option<String>,
    /// Only include tasks which have a candidate group. Value may only be `true`, as `false` is the default behavior.
    pub with_candidate_groups: Option<bool>,
    /// Only include tasks which have no candidate group. Value may only be `true`, as `false` is the default behavior.
    pub without_candidate_groups: Option<bool>,
    /// Only include tasks which have a candidate user. Value may only be `true`, as `false` is the default behavior.
    pub with_candidate_users: Option<bool>,
    /// Only include tasks which have no candidate users. Value may only be `true`, as `false` is the default behavior.
    pub without_candidate_users: Option<bool>,
    /// Only include active tasks. Value may only be `true`, as `false` is the default behavior.
    pub active: Option<bool>,
    /// Only include suspended tasks. Value may only be `true`, as `false` is the default behavior.
    pub suspended: Option<bool>,
    /// Only include tasks that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    pub task_variables: Option<String>,
    /// Only include tasks that belong to process instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`; `notLike`. `key` and `value` may not contain underscore or comma characters.
    pub process_variables: Option<String>,
    /// Only include tasks that belong to case instances that have variables with certain values. Variable filtering expressions are comma-separated and are structured as follows:  A valid parameter value has the form `key_operator_value`. `key` is the variable name, `operator` is the comparison operator to be used and `value` the variable value.  **Note**: Values are always treated as String objects on server side.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    pub case_instance_variables: Option<String>,
    /// Match all variable names in this query case-insensitively. If set `variableName` and `variablename` are treated as equal.
    pub variable_names_ignore_case: Option<bool>,
    /// Match all variable values in this query case-insensitively. If set `variableValue` and `variablevalue` are treated as equal.
    pub variable_values_ignore_case: Option<bool>,
    /// Restrict query to all tasks that are sub tasks of the given task. Takes a task id.
    pub parent_task_id: Option<String>,
    /// Check if task has attachments and/or comments. Value may only be `true`, as `false` is the default behavior. Adding the filter will do additional attachment and comments queries to the database, it might slow down the query in case of tables having high volume of data. This param is not considered for count queries
    pub with_comment_attachment_info: Option<bool>,
    /// Indicates if all the variables visible from task should be retrieved. A variable is visible from the task if it is a local task variable or declared in a parent scope of the task. Value may only be `true`, as `false` is the default behavior.
    pub with_task_variables_in_return: Option<bool>,
    /// Indicates if all the local variables visible from task should be retrieved. Value may only be `true`, as `false` is the default behavior.
    pub with_task_local_variables_in_return: Option<bool>
}

/// struct for passing parameters to the method [`handle_bpmn_error`]
#[derive(Clone, Debug)]
pub struct HandleBpmnErrorParams {
    /// The id of the task a BPMN error is reported for.
    pub id: String,
    pub task_bpmn_error_dto: Option<models::TaskBpmnErrorDto>
}

impl HandleBpmnErrorParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, task_bpmn_error_dto: None }
    }
}

/// struct for passing parameters to the method [`handle_escalation`]
#[derive(Clone, Debug)]
pub struct HandleEscalationParams {
    /// The id of the task in which context a BPMN escalation is reported.
    pub id: String,
    pub task_escalation_dto: Option<models::TaskEscalationDto>
}

impl HandleEscalationParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, task_escalation_dto: None }
    }
}

/// struct for passing parameters to the method [`query_tasks`]
#[derive(Clone, Debug, Default)]
pub struct QueryTasksParams {
    /// Pagination of results. Specifies the index of the first result to return.
    pub first_result: Option<i32>,
    /// Pagination of results. Specifies the maximum number of results to return. Will return less results if there are no more results left.
    pub max_results: Option<i32>,
    pub task_query_dto: Option<models::TaskQueryDto>
}

/// struct for passing parameters to the method [`query_tasks_count`]
#[derive(Clone, Debug, Default)]
pub struct QueryTasksCountParams {
    pub task_query_dto: Option<models::TaskQueryDto>
}

/// struct for passing parameters to the method [`resolve`]
#[derive(Clone, Debug)]
pub struct ResolveParams {
    /// The id of the task to resolve.
    pub id: String,
    pub complete_task_dto: Option<models::CompleteTaskDto>
}

impl ResolveParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, complete_task_dto: None }
    }
}

/// struct for passing parameters to the method [`set_assignee`]
#[derive(Clone, Debug)]
pub struct SetAssigneeParams {
    /// The id of the task to set the assignee for.
    pub id: String,
    /// Provide the id of the user that will be the assignee of the task.
    pub user_id_dto: Option<models::UserIdDto>
}

impl SetAssigneeParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, user_id_dto: None }
    }
}

/// struct for passing parameters to the method [`submit`]
#[derive(Clone, Debug)]
pub struct SubmitParams {
    /// The id of the task to submit the form for.
    pub id: String,
    pub complete_task_dto: Option<models::CompleteTaskDto>
}

impl SubmitParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, complete_task_dto: None }
    }
}

/// struct for passing parameters to the method [`unclaim`]
#[derive(Clone, Debug)]
pub struct UnclaimParams {
    /// The id of the task to unclaim.
    pub id: String
}

impl UnclaimParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id }
    }
}

/// struct for passing parameters to the method [`update_task`]
#[derive(Clone, Debug)]
pub struct UpdateTaskParams {
    /// The id of the task to be updated.
    pub id: String,
    pub task_dto: Option<models::TaskDto>
}

impl UpdateTaskParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, task_dto: None }
    }
}


/// struct for typed errors of method [`claim`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ClaimError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`complete`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CompleteError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`create_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum CreateTaskError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delegate_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DelegateTaskError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`delete_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum DeleteTaskError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_deployed_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDeployedFormError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetFormError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_form_variables`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetFormVariablesError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_rendered_form`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetRenderedFormError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskError {
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_task_count_by_candidate_group`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTaskCountByCandidateGroupError {
    Status400(models::ExceptionDto),
    Status403(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_tasks`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTasksError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`get_tasks_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetTasksCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`handle_bpmn_error`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HandleBpmnErrorError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`handle_escalation`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum HandleEscalationError {
    Status400(models::ExceptionDto),
    Status403(models::AuthorizationExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_tasks`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryTasksError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`query_tasks_count`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum QueryTasksCountError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`resolve`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum ResolveError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`set_assignee`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SetAssigneeError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`submit`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum SubmitError {
    Status400(models::ExceptionDto),
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`unclaim`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UnclaimError {
    Status500(models::ExceptionDto),
    Status401(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}

/// struct for typed errors of method [`update_task`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum UpdateTaskError {
    Status400(models::ExceptionDto),
    Status404(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Claims a task for a specific user.  **Note:** The difference with the [Set Assignee](#tag/Task/operation/setAssignee) method is that here a check is performed to see if the task already has a user assigned to it.
pub async fn claim(configuration: &configuration::Configuration, params: ClaimParams) -> Result<(), Error<ClaimError>> {

    let uri_str = format!("{}/task/{id}/claim", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.user_id_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Completes a task and updates process variables.
pub async fn complete(configuration: &configuration::Configuration, params: CompleteParams) -> Result<Option<std::collections::HashMap<String, models::VariableValueDto>>, Error<CompleteError>> {

    let uri_str = format!("{}/task/{id}/complete", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.complete_task_dto);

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
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)).map(Some),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Creates a new task.
pub async fn create_task(configuration: &configuration::Configuration, params: CreateTaskParams) -> Result<(), Error<CreateTaskError>> {

    let uri_str = format!("{}/task/create", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Delegates a task to another user.
pub async fn delegate_task(configuration: &configuration::Configuration, params: DelegateTaskParams) -> Result<(), Error<DelegateTaskError>> {

    let uri_str = format!("{}/task/{id}/delegate", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.user_id_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Removes a task by id.
pub async fn delete_task(configuration: &configuration::Configuration, params: DeleteTaskParams) -> Result<(), Error<DeleteTaskError>> {

    let uri_str = format!("{}/task/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::DELETE, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the deployed form that is referenced from a given task. For further information please refer to the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#embedded-task-forms).
pub async fn get_deployed_form(configuration: &configuration::Configuration, params: GetDeployedFormParams) -> Result<String, Error<GetDeployedFormError>> {

    let uri_str = format!("{}/task/{id}/deployed-form", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(crate::http::read_text(resp, status, &url).await?)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the form key for a task. The form key corresponds to the `FormData#formKey` property in the engine. This key can be used to do task-specific form rendering in client applications. Additionally, the context path of the containing process application is returned.
pub async fn get_form(configuration: &configuration::Configuration, params: GetFormParams) -> Result<models::FormDto, Error<GetFormError>> {

    let uri_str = format!("{}/task/{id}/form", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::FormDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::FormDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the form variables for a task. The form variables take form data specified on the task into account. If form fields are defined, the variable types and default values of the form fields are taken into account.
pub async fn get_form_variables(configuration: &configuration::Configuration, params: GetFormVariablesParams) -> Result<std::collections::HashMap<String, models::VariableValueDto>, Error<GetFormVariablesError>> {

    let uri_str = format!("{}/task/{id}/form-variables", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.variable_names {
        req_builder = req_builder.query(&[("variableNames", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.deserialize_values {
        req_builder = req_builder.query(&[("deserializeValues", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the rendered form for a task. This method can be used to get the HTML rendering of a [Generated Task Form](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms).
pub async fn get_rendered_form(configuration: &configuration::Configuration, params: GetRenderedFormParams) -> Result<String, Error<GetRenderedFormError>> {

    let uri_str = format!("{}/task/{id}/rendered-form", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        Ok(crate::http::read_text(resp, status, &url).await?)
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves a task by id.
pub async fn get_task(configuration: &configuration::Configuration, params: GetTaskParams) -> Result<models::TaskWithAttachmentAndCommentDto, Error<GetTaskError>> {

    let uri_str = format!("{}/task/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `models::TaskWithAttachmentAndCommentDto`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `models::TaskWithAttachmentAndCommentDto`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the number of tasks for each candidate group.
pub async fn get_task_count_by_candidate_group(configuration: &configuration::Configuration) -> Result<Vec<models::TaskCountByCandidateGroupResultDto>, Error<GetTaskCountByCandidateGroupError>> {

    let uri_str = format!("{}/task/report/candidate-group-count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::TaskCountByCandidateGroupResultDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::TaskCountByCandidateGroupResultDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for tasks that fulfill a given filter. The size of the result set can be retrieved by using the Get Task Count method.  **Security Consideration:** There are several query parameters (such as assigneeExpression) for specifying an EL expression. These are disabled by default to prevent remote code execution. See the section on [security considerations](https://docs.operaton.org/docs/documentation/user-guide/process-engine/securing-custom-code/) for custom code in the user guide for details.
pub async fn get_tasks(configuration: &configuration::Configuration, params: GetTasksParams) -> Result<Vec<models::TaskWithAttachmentAndCommentDto>, Error<GetTasksError>> {

    let uri_str = format!("{}/task", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_id_in {
        req_builder = req_builder.query(&[("taskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_expression {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_like_expression {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLikeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_business_key {
        req_builder = req_builder.query(&[("caseInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_business_key_like {
        req_builder = req_builder.query(&[("caseInstanceBusinessKeyLike", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.case_definition_name_like {
        req_builder = req_builder.query(&[("caseDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee {
        req_builder = req_builder.query(&[("assignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_expression {
        req_builder = req_builder.query(&[("assigneeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_like {
        req_builder = req_builder.query(&[("assigneeLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_like_expression {
        req_builder = req_builder.query(&[("assigneeLikeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_in {
        req_builder = req_builder.query(&[("assigneeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_not_in {
        req_builder = req_builder.query(&[("assigneeNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.owner {
        req_builder = req_builder.query(&[("owner", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.owner_expression {
        req_builder = req_builder.query(&[("ownerExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_group {
        req_builder = req_builder.query(&[("candidateGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_group_like {
        req_builder = req_builder.query(&[("candidateGroupLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_group_expression {
        req_builder = req_builder.query(&[("candidateGroupExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_user {
        req_builder = req_builder.query(&[("candidateUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_user_expression {
        req_builder = req_builder.query(&[("candidateUserExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_assigned_tasks {
        req_builder = req_builder.query(&[("includeAssignedTasks", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.involved_user {
        req_builder = req_builder.query(&[("involvedUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.involved_user_expression {
        req_builder = req_builder.query(&[("involvedUserExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assigned {
        req_builder = req_builder.query(&[("assigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unassigned {
        req_builder = req_builder.query(&[("unassigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key {
        req_builder = req_builder.query(&[("taskDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key_not_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key_like {
        req_builder = req_builder.query(&[("taskDefinitionKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_not_equal {
        req_builder = req_builder.query(&[("nameNotEqual", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_not_like {
        req_builder = req_builder.query(&[("nameNotLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.description {
        req_builder = req_builder.query(&[("description", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.description_like {
        req_builder = req_builder.query(&[("descriptionLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority {
        req_builder = req_builder.query(&[("priority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_priority {
        req_builder = req_builder.query(&[("maxPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.min_priority {
        req_builder = req_builder.query(&[("minPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_date {
        req_builder = req_builder.query(&[("dueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_date_expression {
        req_builder = req_builder.query(&[("dueDateExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_after {
        req_builder = req_builder.query(&[("dueAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_after_expression {
        req_builder = req_builder.query(&[("dueAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_before {
        req_builder = req_builder.query(&[("dueBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_before_expression {
        req_builder = req_builder.query(&[("dueBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_due_date {
        req_builder = req_builder.query(&[("withoutDueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_date {
        req_builder = req_builder.query(&[("followUpDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_date_expression {
        req_builder = req_builder.query(&[("followUpDateExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_after {
        req_builder = req_builder.query(&[("followUpAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_after_expression {
        req_builder = req_builder.query(&[("followUpAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_before {
        req_builder = req_builder.query(&[("followUpBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_before_expression {
        req_builder = req_builder.query(&[("followUpBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_before_or_not_existent {
        req_builder = req_builder.query(&[("followUpBeforeOrNotExistent", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_before_or_not_existent_expression {
        req_builder = req_builder.query(&[("followUpBeforeOrNotExistentExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_on {
        req_builder = req_builder.query(&[("createdOn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_on_expression {
        req_builder = req_builder.query(&[("createdOnExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_after {
        req_builder = req_builder.query(&[("createdAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_after_expression {
        req_builder = req_builder.query(&[("createdAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_before {
        req_builder = req_builder.query(&[("createdBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_before_expression {
        req_builder = req_builder.query(&[("createdBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.updated_after {
        req_builder = req_builder.query(&[("updatedAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.updated_after_expression {
        req_builder = req_builder.query(&[("updatedAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.delegation_state {
        req_builder = req_builder.query(&[("delegationState", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_groups {
        req_builder = req_builder.query(&[("candidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_groups_expression {
        req_builder = req_builder.query(&[("candidateGroupsExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_candidate_groups {
        req_builder = req_builder.query(&[("withCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_candidate_groups {
        req_builder = req_builder.query(&[("withoutCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_candidate_users {
        req_builder = req_builder.query(&[("withCandidateUsers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_candidate_users {
        req_builder = req_builder.query(&[("withoutCandidateUsers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_variables {
        req_builder = req_builder.query(&[("taskVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_variables {
        req_builder = req_builder.query(&[("caseInstanceVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.parent_task_id {
        req_builder = req_builder.query(&[("parentTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_comment_attachment_info {
        req_builder = req_builder.query(&[("withCommentAttachmentInfo", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_task_variables_in_return {
        req_builder = req_builder.query(&[("withTaskVariablesInReturn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_task_local_variables_in_return {
        req_builder = req_builder.query(&[("withTaskLocalVariablesInReturn", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::TaskWithAttachmentAndCommentDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::TaskWithAttachmentAndCommentDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the number of tasks that fulfill a provided filter. Corresponds to the size of the result set when using the [Get Tasks](#tag/Task/operation/getTasks) method.  **Security Consideration:** There are several query parameters (such as assigneeExpression) for specifying an EL expression. These are disabled by default to prevent remote code execution. See the section on [security considerations](https://docs.operaton.org/docs/documentation/user-guide/process-engine/securing-custom-code/) for custom code in the user guide for details.
pub async fn get_tasks_count(configuration: &configuration::Configuration, params: GetTasksCountParams) -> Result<models::CountResultDto, Error<GetTasksCountError>> {

    let uri_str = format!("{}/task/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.task_id {
        req_builder = req_builder.query(&[("taskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_id_in {
        req_builder = req_builder.query(&[("taskIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id {
        req_builder = req_builder.query(&[("processInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_id_in {
        req_builder = req_builder.query(&[("processInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key {
        req_builder = req_builder.query(&[("processInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_expression {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_in {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_like {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_instance_business_key_like_expression {
        req_builder = req_builder.query(&[("processInstanceBusinessKeyLikeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_id {
        req_builder = req_builder.query(&[("processDefinitionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key {
        req_builder = req_builder.query(&[("processDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_key_in {
        req_builder = req_builder.query(&[("processDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name {
        req_builder = req_builder.query(&[("processDefinitionName", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_definition_name_like {
        req_builder = req_builder.query(&[("processDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.execution_id {
        req_builder = req_builder.query(&[("executionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_id {
        req_builder = req_builder.query(&[("caseInstanceId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_business_key {
        req_builder = req_builder.query(&[("caseInstanceBusinessKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_business_key_like {
        req_builder = req_builder.query(&[("caseInstanceBusinessKeyLike", &param_value.to_string())]);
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
    if let Some(ref param_value) = params.case_definition_name_like {
        req_builder = req_builder.query(&[("caseDefinitionNameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_execution_id {
        req_builder = req_builder.query(&[("caseExecutionId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.activity_instance_id_in {
        req_builder = req_builder.query(&[("activityInstanceIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.tenant_id_in {
        req_builder = req_builder.query(&[("tenantIdIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_tenant_id {
        req_builder = req_builder.query(&[("withoutTenantId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee {
        req_builder = req_builder.query(&[("assignee", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_expression {
        req_builder = req_builder.query(&[("assigneeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_like {
        req_builder = req_builder.query(&[("assigneeLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_like_expression {
        req_builder = req_builder.query(&[("assigneeLikeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_in {
        req_builder = req_builder.query(&[("assigneeIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assignee_not_in {
        req_builder = req_builder.query(&[("assigneeNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.owner {
        req_builder = req_builder.query(&[("owner", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.owner_expression {
        req_builder = req_builder.query(&[("ownerExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_group {
        req_builder = req_builder.query(&[("candidateGroup", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_group_like {
        req_builder = req_builder.query(&[("candidateGroupLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_group_expression {
        req_builder = req_builder.query(&[("candidateGroupExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_user {
        req_builder = req_builder.query(&[("candidateUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_user_expression {
        req_builder = req_builder.query(&[("candidateUserExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.include_assigned_tasks {
        req_builder = req_builder.query(&[("includeAssignedTasks", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.involved_user {
        req_builder = req_builder.query(&[("involvedUser", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.involved_user_expression {
        req_builder = req_builder.query(&[("involvedUserExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.assigned {
        req_builder = req_builder.query(&[("assigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.unassigned {
        req_builder = req_builder.query(&[("unassigned", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key {
        req_builder = req_builder.query(&[("taskDefinitionKey", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key_not_in {
        req_builder = req_builder.query(&[("taskDefinitionKeyNotIn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_definition_key_like {
        req_builder = req_builder.query(&[("taskDefinitionKeyLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name {
        req_builder = req_builder.query(&[("name", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_not_equal {
        req_builder = req_builder.query(&[("nameNotEqual", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_like {
        req_builder = req_builder.query(&[("nameLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.name_not_like {
        req_builder = req_builder.query(&[("nameNotLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.description {
        req_builder = req_builder.query(&[("description", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.description_like {
        req_builder = req_builder.query(&[("descriptionLike", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.priority {
        req_builder = req_builder.query(&[("priority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.max_priority {
        req_builder = req_builder.query(&[("maxPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.min_priority {
        req_builder = req_builder.query(&[("minPriority", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_date {
        req_builder = req_builder.query(&[("dueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_date_expression {
        req_builder = req_builder.query(&[("dueDateExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_after {
        req_builder = req_builder.query(&[("dueAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_after_expression {
        req_builder = req_builder.query(&[("dueAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_before {
        req_builder = req_builder.query(&[("dueBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.due_before_expression {
        req_builder = req_builder.query(&[("dueBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_due_date {
        req_builder = req_builder.query(&[("withoutDueDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_date {
        req_builder = req_builder.query(&[("followUpDate", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_date_expression {
        req_builder = req_builder.query(&[("followUpDateExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_after {
        req_builder = req_builder.query(&[("followUpAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_after_expression {
        req_builder = req_builder.query(&[("followUpAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_before {
        req_builder = req_builder.query(&[("followUpBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_before_expression {
        req_builder = req_builder.query(&[("followUpBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_before_or_not_existent {
        req_builder = req_builder.query(&[("followUpBeforeOrNotExistent", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.follow_up_before_or_not_existent_expression {
        req_builder = req_builder.query(&[("followUpBeforeOrNotExistentExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_on {
        req_builder = req_builder.query(&[("createdOn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_on_expression {
        req_builder = req_builder.query(&[("createdOnExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_after {
        req_builder = req_builder.query(&[("createdAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_after_expression {
        req_builder = req_builder.query(&[("createdAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_before {
        req_builder = req_builder.query(&[("createdBefore", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.created_before_expression {
        req_builder = req_builder.query(&[("createdBeforeExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.updated_after {
        req_builder = req_builder.query(&[("updatedAfter", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.updated_after_expression {
        req_builder = req_builder.query(&[("updatedAfterExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.delegation_state {
        req_builder = req_builder.query(&[("delegationState", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_groups {
        req_builder = req_builder.query(&[("candidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.candidate_groups_expression {
        req_builder = req_builder.query(&[("candidateGroupsExpression", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_candidate_groups {
        req_builder = req_builder.query(&[("withCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_candidate_groups {
        req_builder = req_builder.query(&[("withoutCandidateGroups", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_candidate_users {
        req_builder = req_builder.query(&[("withCandidateUsers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.without_candidate_users {
        req_builder = req_builder.query(&[("withoutCandidateUsers", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.active {
        req_builder = req_builder.query(&[("active", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.suspended {
        req_builder = req_builder.query(&[("suspended", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.task_variables {
        req_builder = req_builder.query(&[("taskVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.process_variables {
        req_builder = req_builder.query(&[("processVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.case_instance_variables {
        req_builder = req_builder.query(&[("caseInstanceVariables", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_names_ignore_case {
        req_builder = req_builder.query(&[("variableNamesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.variable_values_ignore_case {
        req_builder = req_builder.query(&[("variableValuesIgnoreCase", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.parent_task_id {
        req_builder = req_builder.query(&[("parentTaskId", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_comment_attachment_info {
        req_builder = req_builder.query(&[("withCommentAttachmentInfo", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_task_variables_in_return {
        req_builder = req_builder.query(&[("withTaskVariablesInReturn", &param_value.to_string())]);
    }
    if let Some(ref param_value) = params.with_task_local_variables_in_return {
        req_builder = req_builder.query(&[("withTaskLocalVariablesInReturn", &param_value.to_string())]);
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

/// Reports a business error in the context of a running task by id. The error code must be specified to identify the BPMN error handler. See the documentation for [Reporting Bpmn Error](https://docs.operaton.org/docs/documentation/reference/bpmn20/tasks/user-task/#reporting-bpmn-error) in User Tasks.
pub async fn handle_bpmn_error(configuration: &configuration::Configuration, params: HandleBpmnErrorParams) -> Result<(), Error<HandleBpmnErrorError>> {

    let uri_str = format!("{}/task/{id}/bpmnError", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.task_bpmn_error_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Reports an escalation in the context of a running task by id. The escalation code must be specified to identify the escalation handler. See the documentation for [Reporting Bpmn Escalation](https://docs.operaton.org/docs/documentation/reference/bpmn20/tasks/user-task/#reporting-bpmn-escalation) in User Tasks.
pub async fn handle_escalation(configuration: &configuration::Configuration, params: HandleEscalationParams) -> Result<(), Error<HandleEscalationError>> {

    let uri_str = format!("{}/task/{id}/bpmnEscalation", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.task_escalation_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Queries for tasks that fulfill a given filter. This method is slightly more powerful than the [Get Tasks](#tag/Task/operation/getTasks) method because it allows filtering by multiple process or task variables of types `String`, `Number` or `Boolean`. The size of the result set can be retrieved by using the [Get Task Count (POST)](#tag/Task/operation/queryTasksCount) method.  **Security Consideration**: There are several parameters (such as `assigneeExpression`) for specifying an EL expression. These are disabled by default to prevent remote code execution. See the section on [security considerations for custom code](https://docs.operaton.org/docs/documentation/user-guide/process-engine/securing-custom-code/) in the user guide for details.
pub async fn query_tasks(configuration: &configuration::Configuration, params: QueryTasksParams) -> Result<Vec<models::TaskWithAttachmentAndCommentDto>, Error<QueryTasksError>> {

    let uri_str = format!("{}/task", configuration.base_path);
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
    req_builder = req_builder.json(&params.task_query_dto);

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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::TaskWithAttachmentAndCommentDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::TaskWithAttachmentAndCommentDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Retrieves the number of tasks that fulfill the given filter. Corresponds to the size of the result set of the [Get Tasks (POST)](#tag/Task/operation/queryTasks) method and takes the same parameters.  **Security Consideration**: There are several parameters (such as `assigneeExpression`) for specifying an EL expression. These are disabled by default to prevent remote code execution. See the section on [security considerations for custom code](https://docs.operaton.org/docs/documentation/user-guide/process-engine/securing-custom-code/) in the user guide for details.
pub async fn query_tasks_count(configuration: &configuration::Configuration, params: QueryTasksCountParams) -> Result<models::CountResultDto, Error<QueryTasksCountError>> {

    let uri_str = format!("{}/task/count", configuration.base_path);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.task_query_dto);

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

/// Resolves a task and updates execution variables.  Resolving a task marks that the assignee is done with the task delegated to them, and that it can be sent back to the owner. Can only be executed when the task has been delegated. The assignee will be set to the owner, who performed the delegation.
pub async fn resolve(configuration: &configuration::Configuration, params: ResolveParams) -> Result<(), Error<ResolveError>> {

    let uri_str = format!("{}/task/{id}/resolve", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.complete_task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Changes the assignee of a task to a specific user.  **Note:** The difference with the [Claim Task](#tag/Task/operation/claim) method is that this method does not check if the task already has a user assigned to it.
pub async fn set_assignee(configuration: &configuration::Configuration, params: SetAssigneeParams) -> Result<(), Error<SetAssigneeError>> {

    let uri_str = format!("{}/task/{id}/assignee", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.user_id_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Completes a task and updates process variables using a form submit. There are two difference between this method and the `complete` method:  * If the task is in state `PENDING` - i.e., has been delegated before, it is not completed but resolved. Otherwise it will be completed. * If the task has Form Field Metadata defined, the process engine will perform backend validation for any form fields which have validators defined. See the [Generated Task Forms](https://docs.operaton.org/docs/documentation/user-guide/task-forms/#generated-task-forms) section of the [User Guide](https://docs.operaton.org/docs/documentation/user-guide/) for more information.
pub async fn submit(configuration: &configuration::Configuration, params: SubmitParams) -> Result<Option<std::collections::HashMap<String, models::VariableValueDto>>, Error<SubmitError>> {

    let uri_str = format!("{}/task/{id}/submit-form", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.complete_task_dto);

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
        if status == reqwest::StatusCode::NO_CONTENT {
            return Ok(None);
        }
        let content = crate::http::read_text(resp, status, &url).await?;
        match content_type {
            ContentType::Json => crate::http::parse_model(&content).map_err(|e| Error::unreadable(status, &url, &headers, &content, e)).map(Some),
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `std::collections::HashMap&lt;String, models::VariableValueDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Resets a task's assignee. If successful, the task is not assigned to a user.
pub async fn unclaim(configuration: &configuration::Configuration, params: UnclaimParams) -> Result<(), Error<UnclaimError>> {

    let uri_str = format!("{}/task/{id}/unclaim", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::POST, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}

/// Updates a task.
pub async fn update_task(configuration: &configuration::Configuration, params: UpdateTaskParams) -> Result<(), Error<UpdateTaskError>> {

    let uri_str = format!("{}/task/{id}", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::PUT, &uri_str);

    if let Some(ref user_agent) = configuration.user_agent {
        req_builder = req_builder.header(reqwest::header::USER_AGENT, user_agent.clone());
    }
    req_builder = req_builder.json(&params.task_dto);

    let resp = crate::http::send(configuration, req_builder).await?;

    let status = resp.status();
    let url = resp.url().to_string();
    let headers = resp.headers().clone();

    if !status.is_client_error() && !status.is_server_error() {
        crate::http::refuse_html(resp, status, &url).await
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for ClaimError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for CompleteError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for CreateTaskError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DelegateTaskError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for DeleteTaskError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetDeployedFormError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetFormError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetFormVariablesError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetRenderedFormError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTaskError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTaskCountByCandidateGroupError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTasksError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for GetTasksCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for HandleBpmnErrorError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for HandleEscalationError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            403 => crate::http::parse_model(body).ok().map(Self::Status403),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryTasksError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for QueryTasksCountError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for ResolveError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SetAssigneeError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for SubmitError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UnclaimError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            _ => None,
        }
    }
}

impl crate::error::ErrorEntity for UpdateTaskError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            404 => crate::http::parse_model(body).ok().map(Self::Status404),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
