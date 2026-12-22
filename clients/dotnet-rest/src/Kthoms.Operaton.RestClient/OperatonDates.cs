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

using System.Globalization;
using System.Text.RegularExpressions;

namespace Kthoms.Operaton.RestClient;

/// <summary>
/// The engine's one date-time form, <c>2030-01-23T13:42:42.000+0200</c>: exactly three fraction digits and an offset
/// without a colon. The engine answers 400 to <c>Z</c>, to <c>+02:00</c> and to missing milliseconds, and reads
/// microseconds as milliseconds, which silently shifts the time.
/// </summary>
public static class OperatonDates
{
    private static readonly Regex Pattern = new(
        "^([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2})(?:\\.([0-9]{1,9}))?(Z|[+-][0-9]{2}:?[0-9]{2})\\z",
        RegexOptions.CultureInvariant);

    /// <summary>Formats a date-time for a body, a query parameter or a form field. Finer than a millisecond is cut off towards the past.</summary>
    public static string Format(DateTimeOffset value)
    {
        var cut = new DateTimeOffset(value.Ticks - (value.Ticks % TimeSpan.TicksPerMillisecond), value.Offset);
        var offset = value.Offset;
        var absolute = offset.Duration();
        return cut.ToString("yyyy-MM-dd'T'HH:mm:ss.fff", CultureInfo.InvariantCulture)
            + (offset < TimeSpan.Zero ? "-" : "+")
            + absolute.Hours.ToString("00", CultureInfo.InvariantCulture)
            + absolute.Minutes.ToString("00", CultureInfo.InvariantCulture);
    }

    /// <summary>Formats a <see cref="DateTime"/> of kind Utc or Local; one of kind Unspecified has no time zone and is refused.</summary>
    public static string Format(DateTime value)
    {
        if (value.Kind == DateTimeKind.Unspecified)
        {
            throw new ArgumentException(
                "a DateTime of Kind Unspecified has no time zone: the engine's date form carries an offset. Use DateTimeOffset, or DateTime.SpecifyKind(value, DateTimeKind.Utc).",
                nameof(value));
        }

        return Format(new DateTimeOffset(value));
    }

    /// <summary>A date without a time (or a time without a date) is not the engine's date-time and is never sent in the language's own form.</summary>
    internal static string RefuseDate(object value) =>
        throw new ArgumentException(
            value.GetType().Name + " is not an engine date-time (2030-01-23T13:42:42.000+0200): the engine reads that one form only. Use DateTimeOffset, or format it yourself with OperatonDates.Format.");

    /// <summary>Reads <c>+0200</c>, <c>+02:00</c> and <c>Z</c>, with zero to nine fraction digits (finer than a millisecond is cut off).</summary>
    public static DateTimeOffset Parse(string text)
    {
        ArgumentNullException.ThrowIfNull(text);
        var match = Pattern.Match(text);
        if (!match.Success)
        {
            throw new FormatException("not a date-time in the engine's form (yyyy-MM-ddTHH:mm:ss[.fraction]Z or +hhmm / +hh:mm): " + text);
        }

        try
        {
            var g = match.Groups;
            var offsetText = g[8].Value;
            var offset = TimeSpan.Zero;
            if (offsetText != "Z")
            {
                var digits = offsetText[1..].Replace(":", string.Empty, StringComparison.Ordinal);
                if (int.Parse(digits[2..], CultureInfo.InvariantCulture) > 59)
                {
                    throw new FormatException("not a date-time in the engine's form: the offset has more than 59 minutes: " + text);
                }

                offset = new TimeSpan(
                    int.Parse(digits[..2], CultureInfo.InvariantCulture),
                    int.Parse(digits[2..], CultureInfo.InvariantCulture),
                    0);
                if (offsetText[0] == '-')
                {
                    offset = -offset;
                }
            }

            var millis = g[7].Success ? int.Parse((g[7].Value + "00")[..3], CultureInfo.InvariantCulture) : 0;
            return new DateTimeOffset(
                int.Parse(g[1].Value, CultureInfo.InvariantCulture),
                int.Parse(g[2].Value, CultureInfo.InvariantCulture),
                int.Parse(g[3].Value, CultureInfo.InvariantCulture),
                int.Parse(g[4].Value, CultureInfo.InvariantCulture),
                int.Parse(g[5].Value, CultureInfo.InvariantCulture),
                int.Parse(g[6].Value, CultureInfo.InvariantCulture),
                millis,
                offset);
        }
        catch (ArgumentOutOfRangeException e)
        {
            throw new FormatException("not a date-time (a field is out of range): " + text, e);
        }
    }
}
