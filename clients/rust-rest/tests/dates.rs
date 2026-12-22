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

//! The engine's date form: writing, reading, and what is refused.

use chrono::{DateTime, FixedOffset};
use operaton_rest_client::{date_value, format_date, parse_date};

fn at(text: &str) -> DateTime<FixedOffset> {
    DateTime::parse_from_rfc3339(text).unwrap()
}

#[test]
fn writes_the_one_form_of_the_engine() {
    let cases = [
        (
            "UTC",
            "2030-01-23T11:42:42.123Z",
            "2030-01-23T11:42:42.123+0000",
        ),
        (
            "positive offset with minutes",
            "2030-01-23T13:42:42.123+05:30",
            "2030-01-23T13:42:42.123+0530",
        ),
        (
            "negative offset",
            "2030-01-23T13:42:42.123-03:30",
            "2030-01-23T13:42:42.123-0330",
        ),
        (
            "plus two hours",
            "2030-01-23T13:42:42+02:00",
            "2030-01-23T13:42:42.000+0200",
        ),
        (
            "zero milliseconds",
            "2030-01-23T11:42:42.000Z",
            "2030-01-23T11:42:42.000+0000",
        ),
        (
            "microseconds are cut off, not shifted",
            "2030-01-23T11:42:42.123456Z",
            "2030-01-23T11:42:42.123+0000",
        ),
        (
            "nanoseconds are cut off, not rounded",
            "2030-01-23T11:42:42.999999999Z",
            "2030-01-23T11:42:42.999+0000",
        ),
        (
            "before 1970 towards the past",
            "1969-12-31T23:59:59.9996Z",
            "1969-12-31T23:59:59.999+0000",
        ),
        (
            "far before 1970",
            "1960-06-15T12:00:00.0009+01:00",
            "1960-06-15T12:00:00.000+0100",
        ),
        (
            "year 0000",
            "0000-01-01T00:00:00Z",
            "0000-01-01T00:00:00.000+0000",
        ),
        (
            "year 9999",
            "9999-12-31T23:59:59.999Z",
            "9999-12-31T23:59:59.999+0000",
        ),
    ];
    for (name, input, expected) in cases {
        assert_eq!(format_date(&at(input)).unwrap(), expected, "{name}");
    }
}

#[test]
fn refuses_what_the_form_cannot_carry() {
    let too_late = FixedOffset::east_opt(0)
        .unwrap()
        .with_ymd_and_hms_opt(10000);
    assert!(format_date(&too_late).is_err(), "year 10000");
    let before_zero = at("0000-01-01T00:00:00Z") - chrono::Duration::seconds(1);
    assert!(format_date(&before_zero).is_err(), "year -1");
    let seconds_offset = chrono::DateTime::from_timestamp(0, 0)
        .unwrap()
        .with_timezone(&FixedOffset::east_opt(3601).unwrap());
    assert!(
        format_date(&seconds_offset).is_err(),
        "an offset with seconds"
    );
}

trait At {
    fn with_ymd_and_hms_opt(self, year: i32) -> DateTime<FixedOffset>;
}

impl At for FixedOffset {
    fn with_ymd_and_hms_opt(self, year: i32) -> DateTime<FixedOffset> {
        use chrono::TimeZone;
        self.with_ymd_and_hms(year, 1, 1, 0, 0, 0).unwrap()
    }
}

#[test]
fn reads_every_form_of_an_offset_and_zero_to_nine_digits() {
    let expected = at("2030-01-23T11:42:42Z");
    for text in [
        "2030-01-23T13:42:42+0200",
        "2030-01-23T13:42:42+02:00",
        "2030-01-23T13:42:42+02",
        "2030-01-23T13:42:42.000+0200",
        "2030-01-23T13:42:42.0+0200",
        "2030-01-23T11:42:42Z",
        "2030-01-23T11:42:42.000000000Z",
    ] {
        assert_eq!(parse_date(text).unwrap(), expected, "{text}");
    }
    for digits in 1..=9 {
        let fraction = "123456789".get(..digits).unwrap();
        let parsed = parse_date(&format!("2030-01-23T11:42:42.{fraction}Z")).unwrap();
        let nanos = format!("{fraction:0<9}").parse::<u32>().unwrap();
        assert_eq!(
            chrono::Timelike::nanosecond(&parsed),
            nanos,
            "{digits} digits"
        );
    }
    // the offset is kept
    assert_eq!(
        parse_date("2030-01-23T13:42:42-03:30")
            .unwrap()
            .offset()
            .local_minus_utc(),
        -(3 * 3600 + 30 * 60)
    );
}

#[test]
fn refuses_texts_that_are_no_date() {
    for text in [
        "",
        "2030-01-23",
        "2030-01-23T13:42:42",
        "2030-01-23 13:42:42Z",
        "2030-01-23T13:42:42.Z",
        "2030-01-23T13:42:42.1234567890Z",
        "2030-01-23T13:42:42z",
        "2030-01-23T13:42:42+2",
        "2030-01-23T13:42:42+0260",
        "2030-01-23T13:42:42+2400",
        "2030-13-23T13:42:42Z",
        "2030-02-30T13:42:42Z",
        "2030-01-23T25:42:42Z",
        "2030-01-23T13:42:42Zjunk",
        "2030-01-23T13:42:42+02:0",
        "+030-01-23T13:42:42Z",
    ] {
        assert!(parse_date(text).is_err(), "{text:?} was read");
    }
}

#[test]
fn writing_and_reading_round_trip_to_the_millisecond() {
    for text in [
        "2030-01-23T13:42:42.123+05:30",
        "1969-12-31T23:59:59.999-08:00",
        "2000-02-29T00:00:00.001Z",
    ] {
        let date = at(text);
        assert_eq!(
            parse_date(&format_date(&date).unwrap()).unwrap(),
            date,
            "{text}"
        );
    }
}

#[test]
fn a_date_inside_an_untyped_value_is_written_in_the_engines_form() {
    let value = date_value(&at("2030-01-23T11:42:42.5Z")).unwrap();
    assert_eq!(value, serde_json::json!("2030-01-23T11:42:42.500+0000"));
}

#[test]
fn nan_cannot_be_part_of_an_untyped_value() {
    // the type of every untyped value is serde_json::Value: it cannot hold NaN or infinity
    assert!(serde_json::Number::from_f64(f64::NAN).is_none());
    assert!(serde_json::Number::from_f64(f64::INFINITY).is_none());
}
