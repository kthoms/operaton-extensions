/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { describe, expect, it } from "vitest";

import { formatDate, parseEngineDate } from "../../src/index.js";

describe("formatDate", () => {
  it.each([
    [
      "an instant in UTC",
      new Date(Date.UTC(2030, 0, 23, 11, 42, 42, 0)),
      "2030-01-23T11:42:42.000+0000",
    ],
    [
      "the milliseconds",
      new Date(Date.UTC(2030, 0, 23, 11, 42, 42, 123)),
      "2030-01-23T11:42:42.123+0000",
    ],
    [
      "zero milliseconds as three digits",
      new Date(Date.UTC(2030, 0, 23, 11, 42, 42, 0)),
      "2030-01-23T11:42:42.000+0000",
    ],
    [
      "an instant read with a positive offset",
      parseEngineDate("2030-01-23T17:12:42.000+05:30"),
      "2030-01-23T11:42:42.000+0000",
    ],
    [
      "an instant read with a negative offset",
      parseEngineDate("2030-01-23T08:42:42.000-03:00"),
      "2030-01-23T11:42:42.000+0000",
    ],
    [
      "microseconds, cut off and not rounded",
      parseEngineDate("2030-01-23T11:42:42.123999Z"),
      "2030-01-23T11:42:42.123+0000",
    ],
    ["an instant before 1970", new Date(-1), "1969-12-31T23:59:59.999+0000"],
    [
      "an instant long before 1970",
      new Date(Date.UTC(1900, 5, 15, 1, 2, 3, 4)),
      "1900-06-15T01:02:03.004+0000",
    ],
    ["the year 1", parseEngineDate("0001-01-01T00:00:00.000Z"), "0001-01-01T00:00:00.000+0000"],
  ])("formats %s", (_name, date, expected) => {
    expect(formatDate(date)).toBe(expected);
  });

  it("refuses an invalid Date", () => {
    expect(() => formatDate(new Date(Number.NaN))).toThrow(RangeError);
    expect(() => formatDate(new Date("not a date"))).toThrow(/invalid Date/);
  });

  it("refuses what is not a Date", () => {
    expect(() => formatDate("2030-01-23T11:42:42.000+0000" as unknown as Date)).toThrow(TypeError);
    expect(() => formatDate(undefined as unknown as Date)).toThrow(TypeError);
    expect(() => formatDate(1_700_000_000_000 as unknown as Date)).toThrow(TypeError);
  });

  it("refuses the years the engine's form cannot carry", () => {
    expect(() => formatDate(new Date(Date.UTC(10_000, 0, 1)))).toThrow(/0000 to 9999/);
    const negative = new Date(0);
    negative.setUTCFullYear(-1);
    expect(() => formatDate(negative)).toThrow(/0000 to 9999/);
  });
});

describe("parseEngineDate", () => {
  const instant = Date.UTC(2030, 0, 23, 11, 42, 42, 0);

  it.each([
    "2030-01-23T13:42:42.000+0200",
    "2030-01-23T13:42:42.000+02:00",
    "2030-01-23T11:42:42.000Z",
    "2030-01-23T11:42:42Z",
    "2030-01-23T11:42:42.0Z",
    "2030-01-23T11:42:42.000000000Z",
    "2030-01-23T11:42:42+0000",
    "2030-01-23T06:42:42.00-0500",
    "2030-01-23T17:12:42.000+0530",
  ])("reads %s", (text) => {
    expect(parseEngineDate(text).getTime()).toBe(instant);
  });

  it.each([
    ["1", 100],
    ["12", 120],
    ["123", 123],
    ["1234", 123],
    ["123456", 123],
    ["123999999", 123],
    ["999999999", 999],
    ["000000001", 0],
  ])("reads %s fraction digits as milliseconds, cutting off the rest", (digits, millis) => {
    expect(parseEngineDate(`2030-01-23T11:42:42.${digits}Z`).getTime()).toBe(instant + millis);
  });

  it("reads instants before 1970 and in the years 0 to 99", () => {
    expect(parseEngineDate("1969-12-31T23:59:59.999+0000").getTime()).toBe(-1);
    expect(parseEngineDate("0050-06-01T00:00:00.000Z").getUTCFullYear()).toBe(50);
    expect(parseEngineDate("2024-02-29T00:00:00.000Z").getUTCDate()).toBe(29);
  });

  it.each([
    "",
    "yesterday",
    "2030-01-23",
    "2030-01-23T11:42:42.000", // no offset: no time zone, no date
    "2030-01-23 11:42:42.000Z",
    "2030-01-23T11:42:42.0000000000Z", // ten fraction digits
    "2030-01-23T11:42:42.Z",
    "2030-02-30T11:42:42.000Z",
    "2023-02-29T11:42:42.000Z",
    "2030-13-01T11:42:42.000Z",
    "2030-00-10T11:42:42.000Z",
    "2030-01-23T24:00:00.000Z",
    "2030-01-23T11:60:00.000Z",
    "2030-01-23T11:42:60.000Z",
    "2030-01-23T11:42:42.000+2500",
    "2030-01-23T11:42:42.000+0260",
    "2030-01-23T11:42:42.000+02",
    "2030-01-23T11:42:42.000z",
    " 2030-01-23T11:42:42.000Z",
    "2030-01-23T11:42:42.000Z ",
  ])("refuses '%s' instead of returning an Invalid Date", (text) => {
    expect(() => parseEngineDate(text)).toThrow(RangeError);
  });

  it.each([null, undefined, 1_700_000_000_000, {}, new Date()])(
    "refuses %s, which is no string",
    (value) => {
      expect(() => parseEngineDate(value)).toThrow(TypeError);
    },
  );

  it("round-trips every millisecond instant it formats", () => {
    for (const time of [
      -62_135_596_800_000, -1, 0, 1, 999, 1_700_000_000_123, 253_402_300_799_999,
    ]) {
      expect(parseEngineDate(formatDate(new Date(time))).getTime()).toBe(time);
    }
  });
});
