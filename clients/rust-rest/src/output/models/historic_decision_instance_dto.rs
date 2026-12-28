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
pub struct HistoricDecisionInstanceDto {
    /// The id of the decision instance.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// The id of the decision definition that this decision instance belongs to.
    #[serde(rename = "decisionDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_id: Option<Option<String>>,
    /// The key of the decision definition that this decision instance belongs to.
    #[serde(rename = "decisionDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_key: Option<Option<String>>,
    /// The name of the decision definition that this decision instance belongs to.
    #[serde(rename = "decisionDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_name: Option<Option<String>>,
    /// The time the instance was evaluated.  [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "evaluationTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub evaluation_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The time after which the instance should be removed by the History Cleanup job. [Default format](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/) `yyyy-MM-dd'T'HH:mm:ss.SSSZ`.
    #[serde(rename = "removalTime", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub removal_time: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// The id of the process definition that this decision instance belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// The key of the process definition that this decision instance belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// The id of the process instance that this decision instance belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// The id of the case definition that this decision instance belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_id: Option<Option<String>>,
    /// The key of the case definition that this decision instance belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_key: Option<Option<String>>,
    /// The id of the case instance that this decision instance belongs to. **Deprecated.** CMMN support is scheduled for removal in a future major release. No replacement is available; remove references to this field when migrating away from CMMN.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// The id of the activity that this decision instance belongs to.
    #[serde(rename = "activityId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id: Option<Option<String>>,
    /// The id of the activity instance that this decision instance belongs to.
    #[serde(rename = "activityInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id: Option<Option<String>>,
    /// The tenant id of the historic decision instance.
    #[serde(rename = "tenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id: Option<Option<String>>,
    /// The id of the authenticated user that has evaluated this decision instance without a process or case instance.
    #[serde(rename = "userId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub user_id: Option<Option<String>>,
    /// The list of decision input values. **Only exists** if `includeInputs` was set to `true` in the query.
    #[serde(rename = "inputs", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub inputs: Option<Option<Vec<models::HistoricDecisionInputInstanceDto>>>,
    /// The list of decision output values. **Only exists** if `includeOutputs` was set to `true` in the query.
    #[serde(rename = "outputs", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub outputs: Option<Option<Vec<models::HistoricDecisionOutputInstanceDto>>>,
    /// The result of the collect aggregation of the decision result if used. `null` if no aggregation was used.
    #[serde(rename = "collectResultValue", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub collect_result_value: Option<Option<f64>>,
    /// The decision instance id of the evaluated root decision. Can be `null` if this instance is the root decision instance of the evaluation.
    #[serde(rename = "rootDecisionInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_decision_instance_id: Option<Option<String>>,
    /// The process instance id of the root process instance that initiated the evaluation of this decision. Can be `null` if this decision instance is not evaluated as part of a BPMN process.
    #[serde(rename = "rootProcessInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_process_instance_id: Option<Option<String>>,
    /// The id of the decision requirements definition that this decision instance belongs to.
    #[serde(rename = "decisionRequirementsDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_requirements_definition_id: Option<Option<String>>,
    /// The key of the decision requirements definition that this decision instance belongs to.
    #[serde(rename = "decisionRequirementsDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_requirements_definition_key: Option<Option<String>>,
}

impl HistoricDecisionInstanceDto {
    pub fn new() -> HistoricDecisionInstanceDto {
        HistoricDecisionInstanceDto {
            id: None,
            decision_definition_id: None,
            decision_definition_key: None,
            decision_definition_name: None,
            evaluation_time: None,
            removal_time: None,
            process_definition_id: None,
            process_definition_key: None,
            process_instance_id: None,
            case_definition_id: None,
            case_definition_key: None,
            case_instance_id: None,
            activity_id: None,
            activity_instance_id: None,
            tenant_id: None,
            user_id: None,
            inputs: None,
            outputs: None,
            collect_result_value: None,
            root_decision_instance_id: None,
            root_process_instance_id: None,
            decision_requirements_definition_id: None,
            decision_requirements_definition_key: None,
        }
    }
}

