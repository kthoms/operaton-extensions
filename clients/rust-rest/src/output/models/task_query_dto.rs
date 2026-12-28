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

/// TaskQueryDto : A Task query which defines a group of Tasks.
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct TaskQueryDto {
    /// Restrict to task with the given id.
    #[serde(rename = "taskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id: Option<Option<String>>,
    /// Restrict to tasks with any of the given ids.
    #[serde(rename = "taskIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_id_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that belong to process instances with the given id.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Restrict to tasks that belong to process instances with the given ids.
    #[serde(rename = "processInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that belong to process instances with the given business key.
    #[serde(rename = "processInstanceBusinessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_business_key: Option<Option<String>>,
    /// Restrict to tasks that belong to process instances with the given business key which  is described by an expression. See the  [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    #[serde(rename = "processInstanceBusinessKeyExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_business_key_expression: Option<Option<String>>,
    /// Restrict to tasks that belong to process instances with one of the give business keys.  The keys need to be in a comma-separated list.
    #[serde(rename = "processInstanceBusinessKeyIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_business_key_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that have a process instance business key that has the parameter  value as a substring.
    #[serde(rename = "processInstanceBusinessKeyLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_business_key_like: Option<Option<String>>,
    /// Restrict to tasks that have a process instance business key that has the parameter  value as a substring and is described by an expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions)  for more information on available functions.
    #[serde(rename = "processInstanceBusinessKeyLikeExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_business_key_like_expression: Option<Option<String>>,
    /// Restrict to tasks that belong to a process definition with the given id.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Restrict to tasks that belong to a process definition with the given key.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Restrict to tasks that belong to a process definition with one of the given keys. The  keys need to be in a comma-separated list.
    #[serde(rename = "processDefinitionKeyIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that belong to a process definition with the given name.
    #[serde(rename = "processDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_name: Option<Option<String>>,
    /// Restrict to tasks that have a process definition name that has the parameter value as  a substring.
    #[serde(rename = "processDefinitionNameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_name_like: Option<Option<String>>,
    /// Restrict to tasks that belong to an execution with the given id.
    #[serde(rename = "executionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub execution_id: Option<Option<String>>,
    /// Restrict to tasks that belong to case instances with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// Restrict to tasks that belong to case instances with the given business key. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceBusinessKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_business_key: Option<Option<String>>,
    /// Restrict to tasks that have a case instance business key that has the parameter value  as a substring.
    #[serde(rename = "caseInstanceBusinessKeyLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_business_key_like: Option<Option<String>>,
    /// Restrict to tasks that belong to a case definition with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_id: Option<Option<String>>,
    /// Restrict to tasks that belong to a case definition with the given key. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_key: Option<Option<String>>,
    /// Restrict to tasks that belong to a case definition with the given name.
    #[serde(rename = "caseDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_name: Option<Option<String>>,
    /// Restrict to tasks that have a case definition name that has the parameter value as a  substring.
    #[serde(rename = "caseDefinitionNameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_name_like: Option<Option<String>>,
    /// Restrict to tasks that belong to a case execution with the given id. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseExecutionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_execution_id: Option<Option<String>>,
    /// Only include tasks which belong to one of the passed and comma-separated activity  instance ids.
    #[serde(rename = "activityInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id_in: Option<Option<Vec<String>>>,
    /// Only include tasks which belong to one of the passed and comma-separated  tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include tasks which belong to no tenant. Value may only be `true`,  as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Restrict to tasks that the given user is assigned to.
    #[serde(rename = "assignee", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee: Option<Option<String>>,
    /// Restrict to tasks that the user described by the given expression is assigned to. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions)  for more information on available functions.
    #[serde(rename = "assigneeExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee_expression: Option<Option<String>>,
    /// Restrict to tasks that have an assignee that has the parameter  value as a substring.
    #[serde(rename = "assigneeLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee_like: Option<Option<String>>,
    /// Restrict to tasks that have an assignee that has the parameter value described by the  given expression as a substring. See the  [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions)  for more information on available functions.
    #[serde(rename = "assigneeLikeExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee_like_expression: Option<Option<String>>,
    /// Only include tasks which are assigned to one of the passed and comma-separated user ids.
    #[serde(rename = "assigneeIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee_in: Option<Option<Vec<String>>>,
    /// Only include tasks which are not assigned to one of the passed and comma-separated user ids.
    #[serde(rename = "assigneeNotIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assignee_not_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that the given user owns.
    #[serde(rename = "owner", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub owner: Option<Option<String>>,
    /// Restrict to tasks that the user described by the given expression owns. See the  [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions)  for more information on available functions.
    #[serde(rename = "ownerExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub owner_expression: Option<Option<String>>,
    /// Only include tasks that are offered to the given group.
    #[serde(rename = "candidateGroup", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub candidate_group: Option<Option<String>>,
    /// Only include tasks that are offered to groups that have the parameter value as a substring.
    #[serde(rename = "candidateGroupLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub candidate_group_like: Option<Option<String>>,
    /// Only include tasks that are offered to the group described by the given expression.  See the  [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions)  for more information on available functions.
    #[serde(rename = "candidateGroupExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub candidate_group_expression: Option<Option<String>>,
    /// Only include tasks that are offered to the given user or to one of his groups.
    #[serde(rename = "candidateUser", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub candidate_user: Option<Option<String>>,
    /// Only include tasks that are offered to the user described by the given expression.  See the  [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions)  for more information on available functions.
    #[serde(rename = "candidateUserExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub candidate_user_expression: Option<Option<String>>,
    /// Also include tasks that are assigned to users in candidate queries. Default is to only  include tasks that are not assigned to any user if you query by candidate user or group(s).
    #[serde(rename = "includeAssignedTasks", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub include_assigned_tasks: Option<Option<bool>>,
    /// Only include tasks that the given user is involved in. A user is involved in a task if  an identity link exists between task and user (e.g., the user is the assignee).
    #[serde(rename = "involvedUser", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub involved_user: Option<Option<String>>,
    /// Only include tasks that the user described by the given expression is involved in. A user is involved in a task if an identity link exists between task and user (e.g., the user is the assignee). See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions.
    #[serde(rename = "involvedUserExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub involved_user_expression: Option<Option<String>>,
    /// If set to `true`, restricts the query to all tasks that are assigned.
    #[serde(rename = "assigned", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub assigned: Option<Option<bool>>,
    /// If set to `true`, restricts the query to all tasks that are unassigned.
    #[serde(rename = "unassigned", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub unassigned: Option<Option<bool>>,
    /// Restrict to tasks that have the given key.
    #[serde(rename = "taskDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_definition_key: Option<Option<String>>,
    /// Restrict to tasks that have one of the given keys. The keys need to be in a comma-separated list.
    #[serde(rename = "taskDefinitionKeyIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_definition_key_in: Option<Option<Vec<String>>>,
    /// Exclude instances by a list of task definition keys. The keys need to be in a comma-separated list.
    #[serde(rename = "taskDefinitionKeyNotIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_definition_key_not_in: Option<Option<Vec<String>>>,
    /// Restrict to tasks that have a key that has the parameter value as a substring.
    #[serde(rename = "taskDefinitionKeyLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_definition_key_like: Option<Option<String>>,
    /// Restrict to tasks that have the given name.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// Restrict to tasks that do not have the given name.
    #[serde(rename = "nameNotEqual", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name_not_equal: Option<Option<String>>,
    /// Restrict to tasks that have a name with the given parameter value as substring.
    #[serde(rename = "nameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name_like: Option<Option<String>>,
    /// Restrict to tasks that do not have a name with the given parameter value as substring.
    #[serde(rename = "nameNotLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name_not_like: Option<Option<String>>,
    /// Restrict to tasks that have the given description.
    #[serde(rename = "description", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub description: Option<Option<String>>,
    /// Restrict to tasks that have a description that has the parameter value as a substring.
    #[serde(rename = "descriptionLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub description_like: Option<Option<String>>,
    /// Restrict to tasks that have the given priority.
    #[serde(rename = "priority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub priority: Option<Option<i32>>,
    /// Restrict to tasks that have a lower or equal priority.
    #[serde(rename = "maxPriority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub max_priority: Option<Option<i32>>,
    /// Restrict to tasks that have a higher or equal priority.
    #[serde(rename = "minPriority", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub min_priority: Option<Option<i32>>,
    /// Restrict to tasks that are due on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.546+0200`.
    #[serde(rename = "dueDate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub due_date: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that are due on the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "dueDateExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub due_date_expression: Option<Option<String>>,
    /// Restrict to tasks that are due after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.435+0200`.
    #[serde(rename = "dueAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub due_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that are due after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "dueAfterExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub due_after_expression: Option<Option<String>>,
    /// Restrict to tasks that are due before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.243+0200`.
    #[serde(rename = "dueBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub due_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that are due before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "dueBeforeExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub due_before_expression: Option<Option<String>>,
    /// Only include tasks which have no due date. Value may only be `true`,  as `false` is the default behavior.
    #[serde(rename = "withoutDueDate", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_due_date: Option<Option<bool>>,
    /// Restrict to tasks that have a followUp date on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.342+0200`.
    #[serde(rename = "followUpDate", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up_date: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that have a followUp date on the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "followUpDateExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up_date_expression: Option<Option<String>>,
    /// Restrict to tasks that have a followUp date after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.542+0200`.
    #[serde(rename = "followUpAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that have a followUp date after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "followUpAfterExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up_after_expression: Option<Option<String>>,
    /// Restrict to tasks that have a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.234+0200`.
    #[serde(rename = "followUpBefore", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up_before: Option<Option<String>>,
    /// Restrict to tasks that have a followUp date before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "followUpBeforeExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up_before_expression: Option<Option<String>>,
    /// Restrict to tasks that have no followUp date or a followUp date before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.432+0200`. The typical use case is to query all `active` tasks for a user for a given date.
    #[serde(rename = "followUpBeforeOrNotExistent", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up_before_or_not_existent: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that have no followUp date or a followUp date before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "followUpBeforeOrNotExistentExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub follow_up_before_or_not_existent_expression: Option<Option<String>>,
    /// Restrict to tasks that were created on the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.324+0200`.
    #[serde(rename = "createdOn", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub created_on: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that were created on the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "createdOnExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub created_on_expression: Option<Option<String>>,
    /// Restrict to tasks that were created after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.342+0200`.
    #[serde(rename = "createdAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub created_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that were created after the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "createdAfterExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub created_after_expression: Option<Option<String>>,
    /// Restrict to tasks that were created before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.332+0200`.
    #[serde(rename = "createdBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub created_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that were created before the date described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "createdBeforeExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub created_before_expression: Option<Option<String>>,
    /// Restrict to tasks that were updated after the given date. Every action that fires  a [task update event](https://docs.operaton.org/docs/documentation/user-guide/process-engine/delegation-code/#task-listener-event-lifecycle) is considered as updating the task. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.332+0200`.
    #[serde(rename = "updatedAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub updated_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to tasks that were updated after the date described by the given expression. Every action that fires  a [task update event](https://docs.operaton.org/docs/documentation/user-guide/process-engine/delegation-code/#task-listener-event-lifecycle) is considered as updating the task. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to a `java.util.Date` or `org.joda.time.DateTime` object.
    #[serde(rename = "updatedAfterExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub updated_after_expression: Option<Option<String>>,
    /// Restrict to tasks that are in the given delegation state. Valid values are `PENDING` and `RESOLVED`.
    #[serde(rename = "delegationState", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub delegation_state: Option<Option<DelegationState>>,
    /// Restrict to tasks that are offered to any of the given candidate groups. Takes a comma-separated list of group names, so for example `developers,support,sales`.
    #[serde(rename = "candidateGroups", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub candidate_groups: Option<Option<Vec<String>>>,
    /// Restrict to tasks that are offered to any of the candidate groups described by the given expression. See the [user guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/expression-language/#internal-context-functions) for more information on available functions. The expression must evaluate to `java.util.List` of Strings.
    #[serde(rename = "candidateGroupsExpression", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub candidate_groups_expression: Option<Option<String>>,
    /// Only include tasks which have a candidate group. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withCandidateGroups", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_candidate_groups: Option<Option<bool>>,
    /// Only include tasks which have no candidate group. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutCandidateGroups", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_candidate_groups: Option<Option<bool>>,
    /// Only include tasks which have a candidate user. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withCandidateUsers", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub with_candidate_users: Option<Option<bool>>,
    /// Only include tasks which have no candidate users. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutCandidateUsers", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_candidate_users: Option<Option<bool>>,
    /// Only include active tasks. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "active", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub active: Option<Option<bool>>,
    /// Only include suspended tasks. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "suspended", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub suspended: Option<Option<bool>>,
    /// A JSON array to only include tasks that have variables with certain values. The array consists of JSON objects with three properties `name`, `operator` and `value`. `name` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. `value` may be of type `String`, `Number` or `Boolean`.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    #[serde(rename = "taskVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub task_variables: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// A JSON array to only include tasks that belong to a process instance with variables with certain values. The array consists of JSON objects with three properties `name`, `operator` and `value`. `name` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. `value` may be of type `String`, `Number` or `Boolean`.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`; `notLike`. `key` and `value` may not contain underscore or comma characters.
    #[serde(rename = "processVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_variables: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// A JSON array to only include tasks that belong to a case instance with variables with certain values. The array consists of JSON objects with three properties `name`, `operator` and `value`. `name` is the variable name, `operator` is the comparison operator to be used and `value` the variable value. `value` may be of type `String`, `Number` or `Boolean`.  Valid `operator` values are: `eq` - equal to; `neq` - not equal to; `gt` - greater than; `gteq` - greater than or equal to; `lt` - lower than; `lteq` - lower than or equal to; `like`. `key` and `value` may not contain underscore or comma characters.
    #[serde(rename = "caseInstanceVariables", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_variables: Option<Option<Vec<models::VariableQueryParameterDto>>>,
    /// Match all variable names in this query case-insensitively. If set `variableName` and `variablename` are treated as equal.
    #[serde(rename = "variableNamesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_names_ignore_case: Option<Option<bool>>,
    /// Match all variable values in this query case-insensitively. If set `variableValue` and `variablevalue` are treated as equal.
    #[serde(rename = "variableValuesIgnoreCase", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub variable_values_ignore_case: Option<Option<bool>>,
    /// Restrict query to all tasks that are sub tasks of the given task. Takes a task id.
    #[serde(rename = "parentTaskId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub parent_task_id: Option<Option<String>>,
    /// A JSON array of nested task queries with OR semantics. A task matches a nested query if it fulfills *at least one* of the query's predicates. With multiple nested queries, a task must fulfill at least one predicate of *each* query ([Conjunctive Normal Form](https://en.wikipedia.org/wiki/Conjunctive_normal_form)).  All task query properties can be used except for: `sorting`, `withCandidateGroups`, `withoutCandidateGroups`, `withCandidateUsers`, `withoutCandidateUsers`  See the [User guide](https://docs.operaton.org/docs/documentation/user-guide/process-engine/process-engine-api/#or-queries) for more information about OR queries.
    #[serde(rename = "orQueries", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub or_queries: Option<Option<Vec<models::TaskQueryDto>>>,
    /// Apply sorting of the result
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::TaskQueryDtoSortingInner>>>,
}

impl TaskQueryDto {
    /// A Task query which defines a group of Tasks.
    pub fn new() -> TaskQueryDto {
        TaskQueryDto {
            task_id: None,
            task_id_in: None,
            process_instance_id: None,
            process_instance_id_in: None,
            process_instance_business_key: None,
            process_instance_business_key_expression: None,
            process_instance_business_key_in: None,
            process_instance_business_key_like: None,
            process_instance_business_key_like_expression: None,
            process_definition_id: None,
            process_definition_key: None,
            process_definition_key_in: None,
            process_definition_name: None,
            process_definition_name_like: None,
            execution_id: None,
            case_instance_id: None,
            case_instance_business_key: None,
            case_instance_business_key_like: None,
            case_definition_id: None,
            case_definition_key: None,
            case_definition_name: None,
            case_definition_name_like: None,
            case_execution_id: None,
            activity_instance_id_in: None,
            tenant_id_in: None,
            without_tenant_id: None,
            assignee: None,
            assignee_expression: None,
            assignee_like: None,
            assignee_like_expression: None,
            assignee_in: None,
            assignee_not_in: None,
            owner: None,
            owner_expression: None,
            candidate_group: None,
            candidate_group_like: None,
            candidate_group_expression: None,
            candidate_user: None,
            candidate_user_expression: None,
            include_assigned_tasks: None,
            involved_user: None,
            involved_user_expression: None,
            assigned: None,
            unassigned: None,
            task_definition_key: None,
            task_definition_key_in: None,
            task_definition_key_not_in: None,
            task_definition_key_like: None,
            name: None,
            name_not_equal: None,
            name_like: None,
            name_not_like: None,
            description: None,
            description_like: None,
            priority: None,
            max_priority: None,
            min_priority: None,
            due_date: None,
            due_date_expression: None,
            due_after: None,
            due_after_expression: None,
            due_before: None,
            due_before_expression: None,
            without_due_date: None,
            follow_up_date: None,
            follow_up_date_expression: None,
            follow_up_after: None,
            follow_up_after_expression: None,
            follow_up_before: None,
            follow_up_before_expression: None,
            follow_up_before_or_not_existent: None,
            follow_up_before_or_not_existent_expression: None,
            created_on: None,
            created_on_expression: None,
            created_after: None,
            created_after_expression: None,
            created_before: None,
            created_before_expression: None,
            updated_after: None,
            updated_after_expression: None,
            delegation_state: None,
            candidate_groups: None,
            candidate_groups_expression: None,
            with_candidate_groups: None,
            without_candidate_groups: None,
            with_candidate_users: None,
            without_candidate_users: None,
            active: None,
            suspended: None,
            task_variables: None,
            process_variables: None,
            case_instance_variables: None,
            variable_names_ignore_case: None,
            variable_values_ignore_case: None,
            parent_task_id: None,
            or_queries: None,
            sorting: None,
        }
    }
}
/// Restrict to tasks that are in the given delegation state. Valid values are `PENDING` and `RESOLVED`.
#[derive(Clone, Debug, Eq, PartialEq, Ord, PartialOrd, Hash, Serialize, Deserialize)]
pub enum DelegationState {
    #[serde(rename = "PENDING")]
    Pending,
    #[serde(rename = "RESOLVED")]
    Resolved,
    /// A value that this version of the client does not know, as the engine sent it.
    #[serde(untagged)]
    Unknown(String),
}

impl Default for DelegationState {
    fn default() -> DelegationState {
        Self::Pending
    }
}

