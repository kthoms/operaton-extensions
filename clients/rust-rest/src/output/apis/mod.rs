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

//! One module per tag of the API; one function per operation.

pub use crate::error::{Error, ResponseContent};

/// Encode everything in path param, except unreserved characters.
/// RFC3986 refers (src: https://www.rfc-editor.org/info/rfc3986/#section-2.3).
const PATH_ENCODING_SET: &percent_encoding::AsciiSet = &percent_encoding::NON_ALPHANUMERIC
    .remove(b'-').remove(b'.').remove(b'_').remove(b'~');

/// Percent-encodes a path parameter so that it stays one segment. An empty value, `.` and `..` are
/// refused: URL parsers resolve them, so that `DELETE /process-instance/{id}/variables/..` would
/// become `DELETE /process-instance/{id}` (and delete the instance).
pub fn path_segment<T: AsRef<str>>(s: T) -> Result<String, crate::error::PathParameterError> {
    let s = s.as_ref();
    if s.is_empty() {
        return Err(crate::error::PathParameterError("a path parameter is empty"));
    }
    if s == "." || s == ".." {
        return Err(crate::error::PathParameterError("a path parameter is '.' or '..', which would name another resource"));
    }
    Ok(percent_encoding::utf8_percent_encode(s, PATH_ENCODING_SET).to_string())
}

/// A required query parameter: an empty string is refused, because the engine answers it with an
/// empty result or an error that does not name the cause.
pub fn required_query(name: &str, value: String) -> Result<String, crate::error::QueryParameterError> {
    if value.is_empty() {
        return Err(crate::error::QueryParameterError(name.to_owned()));
    }
    Ok(value)
}

/// Internal use only
/// A content type supported by this client.
enum ContentType {
    Json,
    Text,
    Unsupported(String)
}

impl From<&str> for ContentType {
    fn from(content_type: &str) -> Self {
        // media types are compared without regard to case (RFC 9110, 8.3.1)
        let lowercase = content_type.to_ascii_lowercase();
        if lowercase.starts_with("application") && lowercase.contains("json") {
            Self::Json
        } else if lowercase.starts_with("text/plain") {
            Self::Text
        } else {
            Self::Unsupported(content_type.to_string())
        }
    }
}

pub mod authorization_api;
pub mod batch_api;
pub mod condition_api;
pub mod decision_definition_api;
pub mod decision_requirements_definition_api;
pub mod deployment_api;
pub mod engine_api;
pub mod event_subscription_api;
pub mod execution_api;
pub mod external_task_api;
pub mod filter_api;
pub mod group_api;
pub mod historic_activity_instance_api;
pub mod historic_batch_api;
pub mod historic_decision_definition_api;
pub mod historic_decision_instance_api;
pub mod historic_decision_requirements_definition_api;
pub mod historic_detail_api;
pub mod historic_external_task_log_api;
pub mod historic_identity_link_log_api;
pub mod historic_incident_api;
pub mod historic_job_log_api;
pub mod historic_process_definition_api;
pub mod historic_process_instance_api;
pub mod historic_task_instance_api;
pub mod historic_user_operation_log_api;
pub mod historic_variable_instance_api;
pub mod history_cleanup_api;
pub mod identity_api;
pub mod incident_api;
pub mod job_api;
pub mod job_definition_api;
pub mod message_api;
pub mod metrics_api;
pub mod migration_api;
pub mod modification_api;
pub mod process_definition_api;
pub mod process_instance_api;
pub mod process_instance_comment_api;
pub mod schema_log_api;
pub mod signal_api;
pub mod task_api;
pub mod task_attachment_api;
pub mod task_comment_api;
pub mod task_identity_link_api;
pub mod task_local_variable_api;
pub mod task_variable_api;
pub mod telemetry_api;
pub mod tenant_api;
pub mod user_api;
pub mod variable_instance_api;
pub mod version_api;

pub mod configuration;
