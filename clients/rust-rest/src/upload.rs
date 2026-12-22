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

//! A file to upload with its name: the engine stores the name as the name of the deployed
//! resource, so a part without one is not sent.

use std::error;
use std::fmt;
use std::path::Path;

/// An upload that cannot be made.
#[derive(Debug)]
#[non_exhaustive]
pub enum UploadError {
    /// The file name is empty.
    EmptyName,
    /// The file name has a control character (a line break would end the header of the part).
    ControlCharacter,
    /// The file name has a quote or a backslash: the engine keeps the escape character that
    /// the multipart header needs, so the resource name would not be the one given.
    QuoteOrBackslash,
    /// The file name starts or ends with white space: the engine cuts it off.
    EdgeWhitespace,
    /// The file name has an encoded word (`=?UTF-8?Q?a=20b?=`) at its start or after white space:
    /// the engine decodes it (up to the first `?=`, a `?` inside the text included) and stores
    /// another name.
    EncodedWord,
    /// The file could not be read.
    Io(std::io::Error),
    /// The path has no file name, or one that is not text.
    NoFileName,
    /// The media type is not valid.
    MediaType(String),
}

impl fmt::Display for UploadError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            UploadError::EmptyName => f.write_str("an upload needs a file name, which is empty"),
            UploadError::Io(e) => write!(f, "the file cannot be read: {e}"),
            UploadError::ControlCharacter => {
                f.write_str("the file name has a control character, which is not allowed")
            }
            UploadError::QuoteOrBackslash => f.write_str(
                "the file name has a quote or a backslash; the engine would store it with an escape character",
            ),
            UploadError::EdgeWhitespace => f.write_str(
                "the file name starts or ends with white space, which the engine would cut off",
            ),
            UploadError::EncodedWord => f.write_str(
                "the file name has an encoded word ('=?charset?Q?text?=') at its start or after white space, which the engine would decode",
            ),
            UploadError::NoFileName => {
                f.write_str("the path has no file name (or it is not valid text)")
            }
            UploadError::MediaType(m) => write!(f, "'{m}' is not a media type"),
        }
    }
}

impl error::Error for UploadError {
    fn source(&self) -> Option<&(dyn error::Error + 'static)> {
        match self {
            // the text carries the message of the read error; the chain below it is the cause
            UploadError::Io(e) => error::Error::source(e),
            _ => None,
        }
    }
}

/// A file part of a request: bytes and the file name the engine sees.
#[derive(Clone, PartialEq, Eq)]
pub struct Upload {
    name: String,
    bytes: Vec<u8>,
    media_type: Option<String>,
}

impl fmt::Debug for Upload {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        // the length, not the content: it can be megabytes, or a secret
        f.debug_struct("Upload")
            .field("name", &self.name)
            .field("bytes", &format_args!("{} bytes", self.bytes.len()))
            .field("media_type", &self.media_type)
            .finish()
    }
}

impl Upload {
    /// An upload from memory, with its file name (`order.bpmn`).
    pub fn from_bytes(
        name: impl Into<String>,
        bytes: impl Into<Vec<u8>>,
    ) -> Result<Upload, UploadError> {
        let name = name.into();
        if name.is_empty() {
            return Err(UploadError::EmptyName);
        }
        if name.chars().any(char::is_control) {
            return Err(UploadError::ControlCharacter);
        }
        if name.starts_with(is_space) || name.ends_with(is_space) {
            return Err(UploadError::EdgeWhitespace);
        }
        if has_encoded_word(&name) {
            return Err(UploadError::EncodedWord);
        }
        if name.contains(['"', '\\']) {
            return Err(UploadError::QuoteOrBackslash);
        }
        Ok(Upload {
            name,
            bytes: bytes.into(),
            media_type: None,
        })
    }

    /// An upload from a file, named after the file; it is read completely into memory.
    pub async fn from_path(path: impl AsRef<Path>) -> Result<Upload, UploadError> {
        let path = path.as_ref();
        let name = path
            .file_name()
            .and_then(|n| n.to_str())
            .ok_or(UploadError::NoFileName)?
            .to_owned();
        let bytes = tokio::fs::read(path).await.map_err(UploadError::Io)?;
        Upload::from_bytes(name, bytes)
    }

    /// The media type of the part (`application/pdf`); without it the part has none.
    pub fn media_type(mut self, media_type: impl Into<String>) -> Result<Upload, UploadError> {
        let media_type = media_type.into();
        reqwest::multipart::Part::bytes(Vec::new())
            .mime_str(&media_type)
            .map_err(|_| UploadError::MediaType(media_type.clone()))?;
        self.media_type = Some(media_type);
        Ok(self)
    }

    /// The file name that is sent.
    pub fn name(&self) -> &str {
        &self.name
    }

    /// The content that is sent.
    pub fn bytes(&self) -> &[u8] {
        &self.bytes
    }

    pub(crate) fn into_part(self) -> Result<reqwest::multipart::Part, UploadError> {
        let mut part = reqwest::multipart::Part::bytes(self.bytes).file_name(self.name);
        if let Some(media_type) = self.media_type {
            part = part
                .mime_str(&media_type)
                .map_err(|_| UploadError::MediaType(media_type))?;
        }
        Ok(part)
    }
}

/// White space as the engine sees it: ASCII only. Measured: it keeps a name that starts or ends
/// with U+00A0 or U+3000, and decodes `=?UTF-8?Q?a<U+00A0>b?=`, so Unicode spaces count neither
/// as an edge nor as a separator here.
fn is_space(c: char) -> bool {
    c.is_ascii_whitespace()
}

/// Whether the name has an encoded word, whatever its charset: `=?charset?Q?text?=` or
/// `=?charset?B?text?=` at the start or after white space (the text has no white space). The
/// engine decodes charsets that other platforms do not know, so the charset is not looked up.
/// Measured: a word inside a name (`a=?UTF-8?Q?b?=`, `(=?UTF-8?Q?a?=)`) or with a space inside is
/// left alone and not refused here.
fn has_encoded_word(name: &str) -> bool {
    name.match_indices("=?").any(|(start, _)| {
        if !name[..start].chars().next_back().is_none_or(is_space) {
            return false;
        }
        let rest = &name[start + 2..];
        let Some((charset, after)) = rest.split_once('?') else {
            return false;
        };
        if charset.is_empty() || charset.contains(is_space) {
            return false;
        }
        let mut chars = after.chars();
        if !matches!(chars.next(), Some('q' | 'Q' | 'b' | 'B')) || chars.next() != Some('?') {
            return false;
        }
        let text = chars.as_str();
        text.find("?=")
            .is_some_and(|end| !text[..end].contains(is_space))
    })
}
