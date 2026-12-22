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

namespace Kthoms.Operaton.RestClient.Tests;

public class DatesTests
{
    public static TheoryData<string, string> Formats => new()
    {
        { "2030-01-23T11:42:42.123+00:00", "2030-01-23T11:42:42.123+0000" },
        { "2030-01-23T17:12:42.123+05:30", "2030-01-23T17:12:42.123+0530" },
        { "2030-01-23T08:12:42.123-03:30", "2030-01-23T08:12:42.123-0330" },
        { "2030-01-23T13:42:42+02:00", "2030-01-23T13:42:42.000+0200" },
        { "2030-01-23T13:42:42.1234567+02:00", "2030-01-23T13:42:42.123+0200" },
        { "2030-01-23T13:42:42.9999999+02:00", "2030-01-23T13:42:42.999+0200" },
        { "1969-12-31T23:59:59.9995+00:00", "1969-12-31T23:59:59.999+0000" },
        { "1969-12-31T23:59:59.0005-05:00", "1969-12-31T23:59:59.000-0500" },
        { "0099-01-02T03:04:05.006+00:00", "0099-01-02T03:04:05.006+0000" },
        { "1800-06-15T12:00:00.5+01:00", "1800-06-15T12:00:00.500+0100" },
    };

    [Theory]
    [MemberData(nameof(Formats))]
    public void FormatsTheEnginesOneForm(string input, string expected) =>
        Assert.Equal(expected, OperatonDates.Format(DateTimeOffset.Parse(input, System.Globalization.CultureInfo.InvariantCulture)));

    [Theory]
    [InlineData("2030-01-23T13:42:42.000+0200", 2030, 1, 23, 11, 42, 42, 0)]
    [InlineData("2030-01-23T13:42:42.000+02:00", 2030, 1, 23, 11, 42, 42, 0)]
    [InlineData("2030-01-23T11:42:42Z", 2030, 1, 23, 11, 42, 42, 0)]
    [InlineData("2030-01-23T11:42:42.1Z", 2030, 1, 23, 11, 42, 42, 100)]
    [InlineData("2030-01-23T11:42:42.123456789Z", 2030, 1, 23, 11, 42, 42, 123)]
    [InlineData("2030-01-23T17:12:42.999999-0000", 2030, 1, 23, 17, 12, 42, 999)]
    [InlineData("2030-01-23T08:12:42.123-0330", 2030, 1, 23, 11, 42, 42, 123)]
    public void ParsesEveryForm(string text, int year, int month, int day, int hour, int minute, int second, int millisecond)
    {
        var parsed = OperatonDates.Parse(text);
        Assert.Equal(new DateTime(year, month, day, hour, minute, second, millisecond, DateTimeKind.Utc), parsed.UtcDateTime);
    }

    [Theory]
    [InlineData("2030-01-23T13:42:42")]
    [InlineData("2030-01-23")]
    [InlineData("2030-02-30T13:42:42Z")]
    [InlineData("2030-01-23T13:42:60Z")]
    [InlineData("2030-01-23T13:42:42+9900")]
    [InlineData("not a date")]
    [InlineData("")]
    public void RefusesWhatIsNoDate(string text) => Assert.Throws<FormatException>(() => OperatonDates.Parse(text));

    [Fact]
    public void RefusesADateTimeOfKindUnspecified()
    {
        var unspecified = new DateTime(2030, 1, 23, 13, 42, 42, DateTimeKind.Unspecified);
        var e = Assert.Throws<ArgumentException>(() => OperatonDates.Format(unspecified));
        Assert.Contains("Unspecified", e.Message, StringComparison.Ordinal);
        Assert.Equal("2030-01-23T13:42:42.000+0000", OperatonDates.Format(new DateTime(2030, 1, 23, 13, 42, 42, DateTimeKind.Utc)));
    }

    [Fact]
    public void ARoundTripKeepsTheMillisecond()
    {
        var value = new DateTimeOffset(2031, 6, 7, 8, 9, 10, 123, TimeSpan.FromMinutes(-210));
        Assert.Equal(value, OperatonDates.Parse(OperatonDates.Format(value)));
    }

    [Theory]
    [InlineData("2030-01-23T13:42:42.000+0200\n")]
    [InlineData("2030-01-23T13:42:42.000+0275")]
    [InlineData("2030-01-23T13:42:42.000+02:75")]
    [InlineData("2030-01-23T13:42:42.000 +0200")]
    public void ADateWithTextAfterItOrAnOffsetOf60MinutesOrMoreIsNotParsed(string text) => Assert.Throws<FormatException>(() => OperatonDates.Parse(text));
}
