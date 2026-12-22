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

/// GroupQueryDto : A group instance query which defines a list of group instances
#[derive(Clone, Default, Debug, PartialEq, Serialize, Deserialize)]
pub struct GroupQueryDto {
    /// Filter by the id of the group.
    #[serde(rename = "id", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id: Option<Option<String>>,
    /// Filter by a JSON string array of group ids.
    #[serde(rename = "idIn", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub id_in: Option<Option<Vec<String>>>,
    /// Filter by the name of the group.
    #[serde(rename = "name", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name: Option<Option<String>>,
    /// Filter by the name that the parameter is a substring of.
    #[serde(rename = "nameLike", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub name_like: Option<Option<String>>,
    /// Filter by the type of the group.
    #[serde(rename = "type", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub r#type: Option<Option<String>>,
    /// Only retrieve groups where the given user id is a member of.
    #[serde(rename = "member", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub member: Option<Option<String>>,
    /// Only retrieve groups which are members of the given tenant.
    #[serde(rename = "memberOfTenant", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub member_of_tenant: Option<Option<String>>,
    /// Apply sorting of the result
    #[serde(rename = "sorting", default, with = "::serde_with::rust::double_option", skip_serializing_if = "Option::is_none")]
    pub sorting: Option<Option<Vec<models::GroupQueryDtoSortingInner>>>,
}

impl GroupQueryDto {
    /// A group instance query which defines a list of group instances
    pub fn new() -> GroupQueryDto {
        GroupQueryDto {
            id: None,
            id_in: None,
            name: None,
            name_like: None,
            r#type: None,
            member: None,
            member_of_tenant: None,
            sorting: None,
        }
    }
}

