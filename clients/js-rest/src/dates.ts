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
/**
 * The engine's one date form: `yyyy-MM-dd'T'HH:mm:ss.SSSZ`, for example `2030-01-23T13:42:42.000+0200`.
 *
 * It answers 400 to `Z`, to an offset with a colon and to a missing millisecond part, and it reads
 * microseconds as milliseconds, which silently shifts the time. Every date this client sends goes
 * through {@link formatDate}; every date it reads goes through {@link parseEngineDate}.
 */

const ENGINE_DATE =
  /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?(?:Z|([+-])(\d{2}):?(\d{2}))$/;

function isDate(value: unknown): value is Date {
  return Object.prototype.toString.call(value) === "[object Date]";
}

/**
 * Formats an instant for the engine: UTC, exactly three fraction digits, the offset `+0000`.
 * Use it for the date filters of `GET /task` and the other query parameters that the OpenAPI
 * document types as plain strings.
 *
 * @throws TypeError when the value is not a Date
 * @throws RangeError when the Date is invalid or its year is outside 0000 to 9999
 */
export function formatDate(value: Date): string {
  if (!isDate(value)) {
    throw new TypeError(`cannot format ${typeof value} as an engine date: pass a Date`);
  }
  if (Number.isNaN(value.getTime())) {
    throw new RangeError("cannot format an invalid Date as an engine date");
  }
  const iso = value.toISOString();
  // outside the years 0000 to 9999 toISOString writes a signed six digit year, which the engine cannot read
  if (iso.length !== 24) {
    throw new RangeError(`the engine's date form covers the years 0000 to 9999, not ${iso}`);
  }
  return `${iso.slice(0, 23)}+0000`;
}

/**
 * Reads a date the engine wrote (or any ISO 8601 date-time with an offset): the offset as `+0200`,
 * `+02:00` or `Z`, and zero to nine fraction digits (finer than a millisecond is cut off, not rounded).
 * It parses the parts itself and does not rely on `new Date(<string>)`, which differs between
 * JavaScript engines for anything but the one standard form.
 *
 * @throws TypeError when the value is not a string
 * @throws RangeError when the text is no date: there is never an `Invalid Date`
 */
export function parseEngineDate(value: unknown): Date {
  if (typeof value !== "string") {
    throw new TypeError(`expected a date string from the engine, got ${typeof value}`);
  }
  const parts = ENGINE_DATE.exec(value);
  if (parts === null) {
    throw new RangeError(
      `'${value}' is not a date-time with an offset (yyyy-MM-dd'T'HH:mm:ss.SSSZ)`,
    );
  }
  const [, year, month, day, hour, minute, second, fraction, sign, offsetHour, offsetMinute] =
    parts;
  const [y, mo, d, h, mi, s] = [year, month, day, hour, minute, second].map(Number) as [
    number,
    number,
    number,
    number,
    number,
    number,
  ];
  const millis = Number(`${fraction ?? ""}00`.slice(0, 3));
  const offset =
    sign === undefined
      ? 0
      : (sign === "-" ? -1 : 1) * (Number(offsetHour) * 60 + Number(offsetMinute));
  const date = new Date(0);
  // setUTCFullYear keeps the years 0 to 99 (Date.UTC would read them as 1900 to 1999)
  date.setUTCFullYear(y, mo - 1, d);
  const rolledOver = date.getUTCMonth() !== mo - 1 || date.getUTCDate() !== d;
  if (
    rolledOver ||
    h > 23 ||
    mi > 59 ||
    s > 59 ||
    Number(offsetHour ?? 0) > 23 ||
    Number(offsetMinute ?? 0) > 59
  ) {
    throw new RangeError(`'${value}' is not a valid date-time`);
  }
  date.setUTCHours(h, mi, s, millis);
  return new Date(date.getTime() - offset * 60_000);
}
