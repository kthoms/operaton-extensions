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

//! The engine's one date form, `2030-01-23T13:42:42.000+0200`.
//!
//! The engine answers 400 to `Z`, to `+02:00` and to a missing millisecond part, and reads
//! microseconds as milliseconds, which silently shifts the time. [`format_date`] writes the one
//! form it accepts (three fraction digits, cut off towards the past; offset without a colon),
//! [`parse_date`] reads what engines and proxies write (`+0200`, `+02:00`, `+02`, `Z`, no fraction
//! or one to nine digits).

use std::error;
use std::fmt;

use chrono::{DateTime, FixedOffset, NaiveDate, TimeZone};
use serde::de::Error as _;
use serde::ser::Error as _;
use serde::{Deserialize, Deserializer, Serializer};

/// A date the engine's form cannot carry, or a text that is no date.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DateError(String);

impl fmt::Display for DateError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl error::Error for DateError {}

/// Writes a date in the engine's form: `2030-01-23T13:42:42.123+0200`. Finer than a millisecond
/// is cut off towards the past, not rounded. Years outside 0000 to 9999 and offsets with seconds
/// cannot be written in that form and are refused.
///
/// Use it for the date filters that the OpenAPI document types as plain strings (`dueAfter`,
/// `createdOn`, ... of `GET /task`, `dueDates` of `GET /job`).
pub fn format_date(date: &DateTime<FixedOffset>) -> Result<String, DateError> {
    use chrono::{Datelike, Timelike};
    let year = date.year();
    if !(0..=9999).contains(&year) {
        return Err(DateError(format!(
            "the year {year} is outside 0000 to 9999, which the engine's date form cannot carry"
        )));
    }
    let offset = date.offset().local_minus_utc();
    if offset % 60 != 0 {
        return Err(DateError(
            "an offset with seconds cannot be written in the engine's date form".to_owned(),
        ));
    }
    // a leap second (nanosecond >= 10^9) is the last millisecond of second 59
    let nanos = date.nanosecond();
    let (second, millis) = if nanos >= 1_000_000_000 {
        (59, 999)
    } else {
        (date.second(), nanos / 1_000_000)
    };
    let sign = if offset < 0 { '-' } else { '+' };
    let minutes = offset.abs() / 60;
    Ok(format!(
        "{:04}-{:02}-{:02}T{:02}:{:02}:{:02}.{:03}{}{:02}{:02}",
        year,
        date.month(),
        date.day(),
        date.hour(),
        date.minute(),
        second,
        millis,
        sign,
        minutes / 60,
        minutes % 60
    ))
}

/// The value of a date inside an untyped JSON value (the `value` of a `Date` variable): the engine's
/// form as a JSON string, never the library's default.
pub fn date_value(date: &DateTime<FixedOffset>) -> Result<serde_json::Value, DateError> {
    format_date(date).map(serde_json::Value::String)
}

fn digits(bytes: &[u8]) -> Option<u32> {
    if bytes.is_empty() || !bytes.iter().all(u8::is_ascii_digit) {
        return None;
    }
    bytes.iter().try_fold(0u32, |acc, b| {
        acc.checked_mul(10)?.checked_add(u32::from(b - b'0'))
    })
}

/// Reads a date of the engine, or of anything that writes the same with another offset notation:
/// `2030-01-23T13:42:42.000+0200`, `...+02:00`, `...+02`, `...Z`, with no fraction digits or one
/// to nine (finer than a millisecond is kept, not rounded).
pub fn parse_date(text: &str) -> Result<DateTime<FixedOffset>, DateError> {
    let bad = || {
        DateError(format!(
            "'{}' is not a date of the form 2030-01-23T13:42:42.000+0200",
            text.chars().take(64).collect::<String>()
        ))
    };
    let b = text.as_bytes();
    if b.len() < 20
        || b[4] != b'-'
        || b[7] != b'-'
        || b[10] != b'T'
        || b[13] != b':'
        || b[16] != b':'
    {
        return Err(bad());
    }
    let year = digits(&b[0..4]).ok_or_else(bad)?;
    let month = digits(&b[5..7]).ok_or_else(bad)?;
    let day = digits(&b[8..10]).ok_or_else(bad)?;
    let hour = digits(&b[11..13]).ok_or_else(bad)?;
    let minute = digits(&b[14..16]).ok_or_else(bad)?;
    let second = digits(&b[17..19]).ok_or_else(bad)?;
    let mut at = 19;
    let mut nanos = 0u32;
    if b[at] == b'.' {
        let start = at + 1;
        let end = start + b[start..].iter().take_while(|c| c.is_ascii_digit()).count();
        if !(1..=9).contains(&(end - start)) {
            return Err(bad());
        }
        let fraction = digits(&b[start..end]).ok_or_else(bad)?;
        nanos = fraction * 10u32.pow(9 - (end - start) as u32);
        at = end;
    }
    let rest = &text[at..];
    let offset_seconds: i32 = if rest == "Z" {
        0
    } else {
        let rb = rest.as_bytes();
        let sign = match rb.first() {
            Some(b'+') => 1,
            Some(b'-') => -1,
            _ => return Err(bad()),
        };
        let (hh, mm) = match rb.len() {
            3 => (digits(&rb[1..3]), Some(0)),
            5 => (digits(&rb[1..3]), digits(&rb[3..5])),
            6 if rb[3] == b':' => (digits(&rb[1..3]), digits(&rb[4..6])),
            _ => return Err(bad()),
        };
        let (hh, mm) = (hh.ok_or_else(bad)?, mm.ok_or_else(bad)?);
        if hh > 23 || mm > 59 {
            return Err(bad());
        }
        sign * (hh * 3600 + mm * 60) as i32
    };
    let naive = NaiveDate::from_ymd_opt(year as i32, month, day)
        .and_then(|d| d.and_hms_nano_opt(hour, minute, second, nanos))
        .ok_or_else(bad)?;
    let offset = FixedOffset::east_opt(offset_seconds).ok_or_else(bad)?;
    offset.from_local_datetime(&naive).single().ok_or_else(bad)
}

/// `#[serde(with = "...")]` for an optional date that may be absent.
pub mod option {
    use super::*;

    /// Writes the date in the engine's form.
    pub fn serialize<S: Serializer>(
        value: &Option<DateTime<FixedOffset>>,
        serializer: S,
    ) -> Result<S::Ok, S::Error> {
        match value {
            Some(date) => serializer.serialize_str(&format_date(date).map_err(S::Error::custom)?),
            None => serializer.serialize_none(),
        }
    }

    /// Reads the date in any of the accepted forms.
    pub fn deserialize<'de, D: Deserializer<'de>>(
        deserializer: D,
    ) -> Result<Option<DateTime<FixedOffset>>, D::Error> {
        Option::<String>::deserialize(deserializer)?
            .map(|text| parse_date(&text).map_err(D::Error::custom))
            .transpose()
    }
}

/// `#[serde(with = "...")]` for a date that is absent (`None`), null (`Some(None)`) or present.
pub mod double_option {
    use super::*;

    /// Writes the date in the engine's form; the caller skips an absent field.
    pub fn serialize<S: Serializer>(
        value: &Option<Option<DateTime<FixedOffset>>>,
        serializer: S,
    ) -> Result<S::Ok, S::Error> {
        match value {
            Some(Some(date)) => {
                serializer.serialize_str(&format_date(date).map_err(S::Error::custom)?)
            }
            _ => serializer.serialize_none(),
        }
    }

    /// Reads the date in any of the accepted forms.
    pub fn deserialize<'de, D: Deserializer<'de>>(
        deserializer: D,
    ) -> Result<Option<Option<DateTime<FixedOffset>>>, D::Error> {
        super::option::deserialize(deserializer).map(Some)
    }
}
