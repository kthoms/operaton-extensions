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

/// struct for passing parameters to the method [`get_decision_statistics`]
#[derive(Clone, Debug)]
pub struct GetDecisionStatisticsParams {
    /// The id of the decision requirements definition.
    pub id: String,
    /// Restrict query results to be based only on specific evaluation instance of a given decision requirements definition.
    pub decision_instance_id: Option<String>
}

impl GetDecisionStatisticsParams {
    /// The parameters with the required ones given and every optional one unset.
    pub fn new(id: String) -> Self {
        Self { id, decision_instance_id: None }
    }
}


/// struct for typed errors of method [`get_decision_statistics`]
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum GetDecisionStatisticsError {
    Status400(models::ExceptionDto),
    Status401(models::ExceptionDto),
    Status500(models::ExceptionDto),
    UnknownValue(serde_json::Value),
}


/// Retrieves evaluation statistics of a given decision requirements definition.
pub async fn get_decision_statistics(configuration: &configuration::Configuration, params: GetDecisionStatisticsParams) -> Result<Vec<models::HistoricDecisionInstanceStatisticsDto>, Error<GetDecisionStatisticsError>> {

    let uri_str = format!("{}/history/decision-requirements-definition/{id}/statistics", configuration.base_path, id=crate::apis::path_segment(&params.id)?);
    let mut req_builder = configuration.client.request(reqwest::Method::GET, &uri_str);

    if let Some(ref param_value) = params.decision_instance_id {
        req_builder = req_builder.query(&[("decisionInstanceId", &param_value.to_string())]);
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
            ContentType::Text => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom("Received `text/plain` content type response that cannot be converted to `Vec&lt;models::HistoricDecisionInstanceStatisticsDto&gt;`"))),
            ContentType::Unsupported(unknown_type) => return Err(Error::unreadable(status, &url, &headers, &content, serde_json::Error::custom(format!("Received `{unknown_type}` content type response that cannot be converted to `Vec&lt;models::HistoricDecisionInstanceStatisticsDto&gt;`")))),
        }
    } else {
        Err(crate::http::error_response(resp).await)
    }
}


impl crate::error::ErrorEntity for GetDecisionStatisticsError {
    fn from_status(status: u16, body: &str) -> Option<Self> {
        match status {
            400 => crate::http::parse_model(body).ok().map(Self::Status400),
            401 => crate::http::parse_model(body).ok().map(Self::Status401),
            500 => crate::http::parse_model(body).ok().map(Self::Status500),
            _ => None,
        }
    }
}
