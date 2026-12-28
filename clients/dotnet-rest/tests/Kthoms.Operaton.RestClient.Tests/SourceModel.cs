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

using System.Text.RegularExpressions;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>One operation of the generated code, read from its sources (the tests keep no list of operations).</summary>
public sealed record Operation(string Api, string Name, string Verb, string Template, bool HasPathParameters);

/// <summary>The generated sources and the files next to them: where the operations and the declared versions are.</summary>
public static class SourceModel
{
    private static readonly Regex Block = new(
        @"public async System\.Threading\.Tasks\.Task<Kthoms\.Operaton\.RestClient\.Client\.ApiResponse<[^\n]*>> (\w+)WithHttpInfoAsync\((?<body>[\s\S]*?)\n        \}\n",
        RegexOptions.CultureInvariant);

    private static readonly Regex Request = new(@"AsynchronousClient\.(Get|Post|Put|Delete|Head|Options|Patch)Async<.*?>\(""([^""]+)""", RegexOptions.CultureInvariant);

    private static readonly Lazy<IReadOnlyList<Operation>> All = new(Read);

    public static string ExtensionFolder { get; } = FindExtensionFolder();

    public static IReadOnlyList<Operation> Operations => All.Value;

    private static string FindExtensionFolder()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir is not null; dir = dir.Parent)
        {
            if (File.Exists(Path.Combine(dir.FullName, "openapi", "spec.properties")))
            {
                return dir.FullName;
            }
        }

        throw new InvalidOperationException("openapi/spec.properties not found above " + AppContext.BaseDirectory);
    }

    private static List<Operation> Read()
    {
        var operations = new List<Operation>();
        var folder = Path.Combine(ExtensionFolder, "src", "Kthoms.Operaton.RestClient", "output", "Api");
        foreach (var file in Directory.GetFiles(folder, "*Api.cs").OrderBy(f => f, StringComparer.Ordinal))
        {
            var api = Path.GetFileNameWithoutExtension(file);
            foreach (Match match in Block.Matches(File.ReadAllText(file)))
            {
                var body = match.Groups["body"].Value;
                var request = Request.Match(body);
                if (!request.Success)
                {
                    throw new InvalidOperationException("no request in the generated operation " + api + "." + match.Groups[1].Value);
                }

                operations.Add(new Operation(api, match.Groups[1].Value, request.Groups[1].Value.ToUpperInvariant(), request.Groups[2].Value, body.Contains("PathParameters.Add", StringComparison.Ordinal)));
            }
        }

        return operations;
    }
}
