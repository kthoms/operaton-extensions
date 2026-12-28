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

/// HistoricDecisionInstanceQueryDto : A historic decision instance query which defines a list of historic decision instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct HistoricDecisionInstanceQueryDto {
    /// Filter by decision instance id.
    #[serde(rename = "decisionInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_instance_id: Option<Option<String>>,
    /// Filter by decision instance ids. Must be a comma-separated list of decision instance ids.
    #[serde(rename = "decisionInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_instance_id_in: Option<Option<Vec<String>>>,
    /// Filter by the decision definition the instances belongs to.
    #[serde(rename = "decisionDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_id: Option<Option<String>>,
    /// Filter by the decision definitions the instances belongs to. Must be a comma-separated list of decision definition ids.
    #[serde(rename = "decisionDefinitionIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_id_in: Option<Option<Vec<String>>>,
    /// Filter by the key of the decision definition the instances belongs to.
    #[serde(rename = "decisionDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_key: Option<Option<String>>,
    /// Filter by the keys of the decision definition the instances belongs to. Must be a comma- separated list of decision definition keys.
    #[serde(rename = "decisionDefinitionKeyIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_key_in: Option<Option<Vec<String>>>,
    /// Filter by the name of the decision definition the instances belongs to.
    #[serde(rename = "decisionDefinitionName", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_name: Option<Option<String>>,
    /// Filter by the name of the decision definition the instances belongs to, that the parameter is a substring of.
    #[serde(rename = "decisionDefinitionNameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_definition_name_like: Option<Option<String>>,
    /// Filter by the process definition the instances belongs to.
    #[serde(rename = "processDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_id: Option<Option<String>>,
    /// Filter by the key of the process definition the instances belongs to.
    #[serde(rename = "processDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_definition_key: Option<Option<String>>,
    /// Filter by the process instance the instances belongs to.
    #[serde(rename = "processInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub process_instance_id: Option<Option<String>>,
    /// Filter by the case definition the instances belongs to.
    #[serde(rename = "caseDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_id: Option<Option<String>>,
    /// Filter by the key of the case definition the instances belongs to.
    #[serde(rename = "caseDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_definition_key: Option<Option<String>>,
    /// Filter by the case instance the instances belongs to.
    #[serde(rename = "caseInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub case_instance_id: Option<Option<String>>,
    /// Filter by the activity ids the instances belongs to. Must be a comma-separated list of acitvity ids.
    #[serde(rename = "activityIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_id_in: Option<Option<Vec<String>>>,
    /// Filter by the activity instance ids the instances belongs to. Must be a comma-separated list of acitvity instance ids.
    #[serde(rename = "activityInstanceIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub activity_instance_id_in: Option<Option<Vec<String>>>,
    /// Filter by a comma-separated list of tenant ids. A historic decision instance must have one of the given tenant ids.
    #[serde(rename = "tenantIdIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub tenant_id_in: Option<Option<Vec<String>>>,
    /// Only include historic decision instances that belong to no tenant. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "withoutTenantId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub without_tenant_id: Option<Option<bool>>,
    /// Restrict to instances that were evaluated before the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM- dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "evaluatedBefore", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub evaluated_before: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to instances that were evaluated after the given date. By [default](https://docs.operaton.org/docs/documentation/reference/rest/overview/date-format/), the date must have the format `yyyy-MM- dd'T'HH:mm:ss.SSSZ`, e.g., `2013-01-23T14:42:45.000+0200`.
    #[serde(rename = "evaluatedAfter", default, with = "crate::dates::double_option", skip_serializing_if = "Option::is_none")]
    pub evaluated_after: Option<Option<chrono::DateTime<chrono::FixedOffset>>>,
    /// Restrict to instances that were evaluated by the given user.
    #[serde(rename = "userId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub user_id: Option<Option<String>>,
    /// Restrict to instances that have a given root decision instance id. This also includes the decision instance with the given id.
    #[serde(rename = "rootDecisionInstanceId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_decision_instance_id: Option<Option<String>>,
    /// Restrict to instances those are the root decision instance of an evaluation. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "rootDecisionInstancesOnly", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub root_decision_instances_only: Option<Option<bool>>,
    /// Filter by the decision requirements definition the instances belongs to.
    #[serde(rename = "decisionRequirementsDefinitionId", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_requirements_definition_id: Option<Option<String>>,
    /// Filter by the key of the decision requirements definition the instances belongs to.
    #[serde(rename = "decisionRequirementsDefinitionKey", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub decision_requirements_definition_key: Option<Option<String>>,
    /// Include input values in the result. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "includeInputs", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub include_inputs: Option<Option<bool>>,
    /// Include output values in the result. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "includeOutputs", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub include_outputs: Option<Option<bool>>,
    /// Disables fetching of byte array input and output values. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "disableBinaryFetching", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub disable_binary_fetching: Option<Option<bool>>,
    /// Disables deserialization of input and output values that are custom objects. Value may only be `true`, as `false` is the default behavior.
    #[serde(rename = "disableCustomObjectDeserialization", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub disable_custom_object_deserialization: Option<Option<bool>>,
}

impl HistoricDecisionInstanceQueryDto {
    /// A historic decision instance query which defines a list of historic decision instances
    pub fn new() -> HistoricDecisionInstanceQueryDto {
        HistoricDecisionInstanceQueryDto {
            decision_instance_id: None,
            decision_instance_id_in: None,
            decision_definition_id: None,
            decision_definition_id_in: None,
            decision_definition_key: None,
            decision_definition_key_in: None,
            decision_definition_name: None,
            decision_definition_name_like: None,
            process_definition_id: None,
            process_definition_key: None,
            process_instance_id: None,
            case_definition_id: None,
            case_definition_key: None,
            case_instance_id: None,
            activity_id_in: None,
            activity_instance_id_in: None,
            tenant_id_in: None,
            without_tenant_id: None,
            evaluated_before: None,
            evaluated_after: None,
            user_id: None,
            root_decision_instance_id: None,
            root_decision_instances_only: None,
            decision_requirements_definition_id: None,
            decision_requirements_definition_key: None,
            include_inputs: None,
            include_outputs: None,
            disable_binary_fetching: None,
            disable_custom_object_deserialization: None,
        }
    }
}

