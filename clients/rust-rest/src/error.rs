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

//! The error of every call: transport, reading, and the engine's answer with its status and body.

use std::error;
use std::fmt;

use crate::configuration::ConfigurationError;
use crate::dates::DateError;
use crate::upload::UploadError;

/// An answer outside 2xx (a redirect included: redirects are not followed): the status, the
/// complete body, and, when the body is the engine's error (`{"type": "...", "message": "..."}`),
/// its type and message.
#[derive(Clone)]
pub struct ResponseContent<T> {
    /// The HTTP status.
    pub status: reqwest::StatusCode,
    /// The complete body as text, as the engine (or a proxy in front of it) sent it.
    pub content: String,
    /// The body as the error type of the operation, when it fits one of the documented answers.
    pub entity: Option<T>,
    /// The `type` of the engine's error, for example `InvalidRequestException`.
    pub error_type: Option<String>,
    /// The `message` of the engine's error.
    pub error_message: Option<String>,
    /// The headers of the answer that are kept: all of them for a redirect (`Location`), none otherwise.
    pub headers: reqwest::header::HeaderMap,
}

impl<T> ResponseContent<T> {
    /// Reads `type` and `message` out of the body, when the body is the engine's error.
    pub fn new(status: reqwest::StatusCode, content: String, entity: Option<T>) -> Self {
        let (error_type, error_message) = match serde_json::from_str::<serde_json::Value>(&content)
        {
            Ok(serde_json::Value::Object(object)) => (
                object
                    .get("type")
                    .and_then(|v| v.as_str())
                    .map(str::to_owned),
                object
                    .get("message")
                    .and_then(|v| v.as_str())
                    .map(str::to_owned),
            ),
            _ => (None, None),
        };
        ResponseContent {
            status,
            content,
            entity,
            error_type,
            error_message,
            headers: reqwest::header::HeaderMap::new(),
        }
    }
}

/// Shows the names of the kept headers, not their values (a `Set-Cookie` or a token in a
/// `Location`); the values stay readable in `headers`.
impl<T: fmt::Debug> fmt::Debug for ResponseContent<T> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ResponseContent")
            .field("status", &self.status)
            .field("content", &self.content)
            .field("entity", &self.entity)
            .field("error_type", &self.error_type)
            .field("error_message", &self.error_message)
            .field(
                "headers",
                &self
                    .headers
                    .keys()
                    .map(|name| name.as_str())
                    .collect::<Vec<_>>(),
            )
            .finish()
    }
}

/// A success answer that cannot be read as the model says (HTML from a proxy, broken JSON).
#[derive(Debug)]
pub struct UnreadableResponse {
    /// The HTTP status.
    pub status: reqwest::StatusCode,
    /// The URL that was called.
    pub url: String,
    /// The complete body.
    pub body: String,
    /// What the parser said.
    pub source: serde_json::Error,
}

/// What can go wrong with a call. `T` is the typed error body of the operation.
#[derive(Debug)]
pub enum Error<T> {
    /// No answer (connection, DNS, TLS, timeout), or the answer could not be received.
    Reqwest(reqwest::Error),
    /// A request body that cannot be written as JSON.
    Serde(serde_json::Error),
    /// A success answer that cannot be read: its status, URL and body are in it.
    Unreadable(Box<UnreadableResponse>),
    /// A file could not be read.
    Io(std::io::Error),
    /// A date that the engine's form cannot carry.
    Date(DateError),
    /// A file part that cannot be sent.
    Upload(UploadError),
    /// A path parameter that cannot be sent.
    PathParameter(PathParameterError),
    /// The configuration cannot be used.
    Configuration(ConfigurationError),
    /// The engine answered with an error status (or with a redirect).
    ResponseError(Box<ResponseContent<T>>),
}

/// A path parameter the client refuses to send: empty, `.` or `..` would change which resource the
/// URL names.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PathParameterError(pub(crate) &'static str);

impl fmt::Display for PathParameterError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.0)
    }
}

impl error::Error for PathParameterError {}

impl<T> Error<T> {
    pub(crate) fn unreadable(
        status: reqwest::StatusCode,
        url: &str,
        body: &str,
        source: serde_json::Error,
    ) -> Self {
        Error::Unreadable(Box::new(UnreadableResponse {
            status,
            url: url.to_owned(),
            body: body.to_owned(),
            source,
        }))
    }

    /// The HTTP status of the answer, when there was one that is an error or cannot be read.
    pub fn status(&self) -> Option<reqwest::StatusCode> {
        match self {
            Error::ResponseError(response) => Some(response.status),
            Error::Unreadable(response) => Some(response.status),
            _ => None,
        }
    }

    /// The complete body of the error answer.
    pub fn body(&self) -> Option<&str> {
        match self {
            Error::ResponseError(response) => Some(&response.content),
            Error::Unreadable(response) => Some(&response.body),
            _ => None,
        }
    }

    /// The `type` of the engine's error (`RestException`, `InvalidRequestException`, ...).
    pub fn engine_type(&self) -> Option<&str> {
        match self {
            Error::ResponseError(response) => response.error_type.as_deref(),
            _ => None,
        }
    }

    /// The `message` of the engine's error.
    pub fn engine_message(&self) -> Option<&str> {
        match self {
            Error::ResponseError(response) => response.error_message.as_deref(),
            _ => None,
        }
    }
}

const SHOWN_BODY: usize = 1000;

fn shorten(body: &str) -> String {
    match body.char_indices().nth(SHOWN_BODY) {
        Some((end, _)) => format!("{}... ({} bytes)", &body[..end], body.len()),
        None => body.to_owned(),
    }
}

impl<T> fmt::Display for Error<T> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::Reqwest(e) => {
                // reqwest's own text is "error sending request"; the reason (refused, DNS, TLS)
                // is in the chain of causes, and a platform may wrap several of them
                write!(f, "error in reqwest: {e}")?;
                let mut cause = error::Error::source(e);
                while let Some(c) = cause {
                    write!(f, ": {c}")?;
                    cause = c.source();
                }
                Ok(())
            }
            Error::Serde(e) => write!(f, "error in serde: {e}"),
            Error::Unreadable(r) => write!(
                f,
                "the answer of {} (status {}) cannot be read: {}; body: {}",
                r.url,
                r.status,
                r.source,
                shorten(&r.body)
            ),
            Error::Io(e) => write!(f, "error in IO: {e}"),
            Error::Date(e) => write!(f, "error in date: {e}"),
            Error::Upload(e) => write!(f, "error in upload: {e}"),
            Error::PathParameter(e) => write!(f, "error in path parameter: {e}"),
            Error::Configuration(e) => write!(f, "error in configuration: {e}"),
            Error::ResponseError(response) => {
                write!(f, "error in response: status code {}", response.status)?;
                match (&response.error_type, &response.error_message) {
                    (Some(kind), Some(message)) => write!(f, ": {kind}: {message}"),
                    (None, Some(message)) => write!(f, ": {message}"),
                    (Some(kind), None) => write!(f, ": {kind}"),
                    (None, None) if response.content.is_empty() => Ok(()),
                    (None, None) => write!(f, ": {}", shorten(&response.content)),
                }
            }
        }
    }
}

impl<T: fmt::Debug> error::Error for Error<T> {
    fn source(&self) -> Option<&(dyn error::Error + 'static)> {
        match self {
            Error::Reqwest(e) => Some(e),
            Error::Serde(e) => Some(e),
            Error::Unreadable(r) => Some(&r.source),
            Error::Io(e) => Some(e),
            Error::Date(e) => Some(e),
            Error::Upload(e) => Some(e),
            Error::PathParameter(e) => Some(e),
            Error::Configuration(e) => Some(e),
            Error::ResponseError(_) => None,
        }
    }
}

macro_rules! from_error {
    ($($source:ty => $variant:ident),* $(,)?) => {$(
        impl<T> From<$source> for Error<T> {
            fn from(e: $source) -> Self {
                Error::$variant(e)
            }
        }
    )*};
}

from_error! {
    reqwest::Error => Reqwest,
    serde_json::Error => Serde,
    std::io::Error => Io,
    DateError => Date,
    UploadError => Upload,
    PathParameterError => PathParameter,
    ConfigurationError => Configuration,
}
