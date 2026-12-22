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
//!
//! Ported from the `rust` templates of OpenAPI Generator 7.28.0 (Apache-2.0,
//! <https://github.com/OpenAPITools/openapi-generator>): the shape of `Error<T>` and
//! `ResponseContent<T>` (`reqwest/api_mod.mustache`, `error.rs`), changed heavily: every variant
//! beyond the generator's, the reading of error answers and the choice of the typed body are
//! written here.

use std::error;
use std::fmt;
use std::sync::Arc;

use crate::configuration::ConfigurationError;
use crate::dates::DateError;
use crate::upload::UploadError;

/// The typed body of an error answer of an operation: the generated enum of the operation, whose
/// variant is chosen by the HTTP status (`Status404` for a 404), never by trying the variants.
pub trait ErrorEntity: Sized {
    /// The body as the variant the document names for this status, when it names one and the
    /// body fits it.
    fn from_status(status: u16, body: &str) -> Option<Self>;
}

impl ErrorEntity for () {
    fn from_status(_status: u16, _body: &str) -> Option<Self> {
        None
    }
}

/// An answer outside 2xx (a redirect included: redirects are not followed): the status, the
/// headers, the body, and, when the body is the engine's error (`{"type": "...", "message":
/// "..."}`), its type and message. When the body was cut short (the connection closed or the
/// deadline passed while it was read) the part that arrived is in `content` and the read error is
/// in `read_error` and is the cause of the [`Error`].
#[derive(Clone)]
#[non_exhaustive]
pub struct ResponseContent<T> {
    /// The HTTP status.
    pub status: reqwest::StatusCode,
    /// The body as text (the part that was read, when it was cut short), as the engine (or a proxy
    /// in front of it) sent it.
    pub content: String,
    /// The body as the error type of the operation: the variant the document names for exactly
    /// this status, when the body fits it.
    pub entity: Option<T>,
    /// The `type` of the engine's error, for example `InvalidRequestException`.
    pub error_type: Option<String>,
    /// The `message` of the engine's error.
    pub error_message: Option<String>,
    /// The headers of the answer (`Retry-After`, `WWW-Authenticate`, `Location`, ...). Their values
    /// are not in the text or `Debug` form of an error, only their names.
    pub headers: reqwest::header::HeaderMap,
    /// Why the body could not be read completely, when it could not.
    pub read_error: Option<Arc<reqwest::Error>>,
}

impl<T> ResponseContent<T> {
    pub(crate) fn new(
        status: reqwest::StatusCode,
        headers: reqwest::header::HeaderMap,
        content: String,
        read_error: Option<reqwest::Error>,
    ) -> Self {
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
            entity: None,
            error_type,
            error_message,
            headers,
            read_error: read_error.map(|e| Arc::new(e.without_url())),
        }
    }

    pub(crate) fn without_entity<U>(self) -> ResponseContent<U> {
        ResponseContent {
            status: self.status,
            content: self.content,
            entity: None,
            error_type: self.error_type,
            error_message: self.error_message,
            headers: self.headers,
            read_error: self.read_error,
        }
    }
}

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
            .field("read_error", &self.read_error)
            .finish()
    }
}

/// A success answer that cannot be read as the model says (HTML from a proxy, broken JSON), or
/// whose body ended early (the connection closed, or the deadline passed while it was read).
#[derive(Clone)]
#[non_exhaustive]
pub struct UnreadableResponse {
    /// The HTTP status.
    pub status: reqwest::StatusCode,
    /// The URL that was called, without user info, query and fragment (a filter value or a token
    /// in a query would otherwise be in every log line that prints the error).
    pub url: String,
    /// The complete body (the part that arrived, when `read_error` is set).
    pub body: String,
    /// What the parser said.
    pub source: Arc<serde_json::Error>,
    /// The headers of the answer (`Location`, a correlation id of a proxy). Their values are not in
    /// the text or `Debug` form of the error, only their names.
    pub headers: reqwest::header::HeaderMap,
    /// Why the body could not be read completely, when it could not.
    pub read_error: Option<Arc<reqwest::Error>>,
}

impl fmt::Debug for UnreadableResponse {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("UnreadableResponse")
            .field("status", &self.status)
            .field("url", &self.url)
            .field("body", &self.body)
            .field("source", &self.source)
            .field(
                "headers",
                &self
                    .headers
                    .keys()
                    .map(|name| name.as_str())
                    .collect::<Vec<_>>(),
            )
            .field("read_error", &self.read_error)
            .finish()
    }
}

/// What can go wrong with a call. `T` is the typed error body of the operation.
#[derive(Debug)]
#[non_exhaustive]
pub enum Error<T> {
    /// No answer, or one that could not be received: connection, DNS, TLS, timeout. The reason is
    /// in the text of the error.
    Reqwest(reqwest::Error),
    /// The request could not be built, so nothing was sent (for example a date in a body that the
    /// engine's form cannot carry).
    Request(reqwest::Error),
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
    /// A required query parameter that is empty: nothing was sent.
    QueryParameter(QueryParameterError),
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

/// A required query parameter that is an empty string: the engine answers `userId=` with an empty
/// result or an error that does not name the cause, so it is refused before anything is sent.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct QueryParameterError(pub(crate) String);

impl QueryParameterError {
    /// The name of the parameter that is empty.
    pub fn name(&self) -> &str {
        &self.0
    }
}

impl fmt::Display for QueryParameterError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "the required query parameter '{}' is empty", self.0)
    }
}

impl error::Error for QueryParameterError {}

/// A URL for a message: no user info, no query, no fragment.
pub(crate) fn redact_url(url: &str) -> String {
    match reqwest::Url::parse(url) {
        Ok(parsed) => {
            let mut text = format!("{}://", parsed.scheme());
            if let Some(host) = parsed.host_str() {
                text.push_str(host);
            }
            if let Some(port) = parsed.port() {
                text.push_str(&format!(":{port}"));
            }
            text.push_str(parsed.path());
            text
        }
        Err(_) => "<unparseable URL>".to_owned(),
    }
}

impl<T> Error<T> {
    pub(crate) fn unreadable(
        status: reqwest::StatusCode,
        url: &str,
        headers: &reqwest::header::HeaderMap,
        body: &str,
        source: serde_json::Error,
    ) -> Self {
        Error::Unreadable(Box::new(UnreadableResponse {
            status,
            url: redact_url(url),
            body: body.to_owned(),
            source: Arc::new(source),
            headers: headers.clone(),
            read_error: None,
        }))
    }

    /// A success answer whose body ended early.
    pub(crate) fn cut_short(
        status: reqwest::StatusCode,
        url: &str,
        headers: &reqwest::header::HeaderMap,
        body: &str,
        read_error: reqwest::Error,
    ) -> Self {
        use serde::de::Error as _;
        Error::Unreadable(Box::new(UnreadableResponse {
            status,
            url: redact_url(url),
            body: body.to_owned(),
            source: Arc::new(serde_json::Error::custom("the body ended early")),
            headers: headers.clone(),
            read_error: Some(Arc::new(read_error.without_url())),
        }))
    }

    /// Whether the call ran out of time: while it was sent, or while the body was read (of a
    /// success answer or of an error answer).
    pub fn is_timeout(&self) -> bool {
        match self {
            Error::Reqwest(e) | Error::Request(e) => e.is_timeout(),
            Error::Unreadable(r) => r
                .read_error
                .as_deref()
                .is_some_and(reqwest::Error::is_timeout),
            Error::ResponseError(r) => r
                .read_error
                .as_deref()
                .is_some_and(reqwest::Error::is_timeout),
            _ => false,
        }
    }

    /// The HTTP status of the answer, when there was one that is an error or cannot be read.
    pub fn status(&self) -> Option<reqwest::StatusCode> {
        match self {
            Error::ResponseError(response) => Some(response.status),
            Error::Unreadable(response) => Some(response.status),
            _ => None,
        }
    }

    /// The body of the error answer (the part that was read, when it was cut short).
    pub fn body(&self) -> Option<&str> {
        match self {
            Error::ResponseError(response) => Some(&response.content),
            Error::Unreadable(response) => Some(&response.body),
            _ => None,
        }
    }

    /// The headers of the error answer.
    pub fn headers(&self) -> Option<&reqwest::header::HeaderMap> {
        match self {
            Error::ResponseError(response) => Some(&response.headers),
            Error::Unreadable(response) => Some(&response.headers),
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

/// reqwest's own text is "error sending request"; the reason (refused, DNS, TLS) is in the chain
/// of causes, and a platform may wrap several of them. The text carries the whole chain, and
/// `source()` of the variant ends there, so that reporters that walk the chain do not print every
/// cause twice.
fn write_chain(f: &mut fmt::Formatter<'_>, e: &reqwest::Error) -> fmt::Result {
    write!(f, "{e}")?;
    let mut cause = error::Error::source(e);
    while let Some(c) = cause {
        write!(f, ": {c}")?;
        cause = c.source();
    }
    Ok(())
}

/// The top message of a read error, `timed out` for a deadline; the causes below it are its
/// `source()` chain, which a reporter walks, so they are not repeated in the text.
fn reason(e: &reqwest::Error) -> String {
    if e.is_timeout() {
        "timed out".to_owned()
    } else {
        e.to_string()
    }
}

impl<T> fmt::Display for Error<T> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::Reqwest(e) => {
                f.write_str("error in reqwest: ")?;
                write_chain(f, e)
            }
            Error::Request(e) => {
                f.write_str("the request could not be built, nothing was sent: ")?;
                write_chain(f, e)
            }
            Error::Serde(e) => write!(f, "error in serde: {e}"),
            Error::Unreadable(r) => match &r.read_error {
                Some(read_error) => write!(
                    f,
                    "the answer of {} (status {}) was cut short ({}); body so far: {}",
                    r.url,
                    r.status,
                    reason(read_error),
                    shorten(&r.body)
                ),
                None => write!(
                    f,
                    "the answer of {} (status {}) cannot be read: {}; body: {}",
                    r.url,
                    r.status,
                    r.source,
                    shorten(&r.body)
                ),
            },
            Error::Io(e) => write!(f, "error in IO: {e}"),
            Error::Date(e) => write!(f, "error in date: {e}"),
            Error::Upload(e) => write!(f, "error in upload: {e}"),
            Error::PathParameter(e) => write!(f, "error in path parameter: {e}"),
            Error::QueryParameter(e) => write!(f, "error in query parameter: {e}"),
            Error::Configuration(e) => write!(f, "error in configuration: {e}"),
            Error::ResponseError(response) => {
                write!(f, "error in response: status code {}", response.status)?;
                match (&response.error_type, &response.error_message) {
                    (Some(kind), Some(message)) => write!(f, ": {kind}: {message}")?,
                    (None, Some(message)) => write!(f, ": {message}")?,
                    (Some(kind), None) => write!(f, ": {kind}")?,
                    (None, None) if response.content.is_empty() => {}
                    (None, None) => write!(f, ": {}", shorten(&response.content))?,
                }
                if let Some(read_error) = &response.read_error {
                    write!(f, " (the body is cut short: {})", reason(read_error))?;
                }
                Ok(())
            }
        }
    }
}

impl<T: fmt::Debug> error::Error for Error<T> {
    /// The text of every variant carries the message of its cause, so `source()` returns the chain
    /// *below* it: a reporter that prints the text and then every source prints each message once.
    /// The cause itself is in the variant (`Serde(e)`, `Io(e)`, ...).
    fn source(&self) -> Option<&(dyn error::Error + 'static)> {
        match self {
            Error::Reqwest(_) | Error::Request(_) => None,
            Error::Serde(e) => error::Error::source(e),
            Error::Unreadable(r) => match &r.read_error {
                Some(read_error) => error::Error::source(read_error.as_ref()),
                None => error::Error::source(&*r.source),
            },
            Error::Io(e) => error::Error::source(e),
            Error::Date(e) => error::Error::source(e),
            Error::Upload(e) => error::Error::source(e),
            Error::PathParameter(e) => error::Error::source(e),
            Error::QueryParameter(e) => error::Error::source(e),
            Error::Configuration(e) => error::Error::source(e),
            Error::ResponseError(r) => r
                .read_error
                .as_deref()
                .and_then(|e| error::Error::source(e)),
        }
    }
}

/// reqwest's errors carry the URL of the request, with its query and user info: it is removed, so
/// that no text or `Debug` form of an error shows a filter value or a token.
impl<T> From<reqwest::Error> for Error<T> {
    fn from(e: reqwest::Error) -> Self {
        Error::Reqwest(e.without_url())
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
    serde_json::Error => Serde,
    std::io::Error => Io,
    DateError => Date,
    UploadError => Upload,
    PathParameterError => PathParameter,
    QueryParameterError => QueryParameter,
    ConfigurationError => Configuration,
}
