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

using System.Reflection;
using System.Text.RegularExpressions;
using Microsoft.CodeAnalysis;
using Microsoft.CodeAnalysis.CSharp;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>Every <c>csharp</c> block of the README compiles, and the first program runs against the engine.</summary>
[Collection(EngineCollection.Name)]
public class ReadmeTests
{
    /// <summary>What <c>dotnet new console</c> turns on (ImplicitUsings), which the README's program relies on.</summary>
    private const string ImplicitUsings =
        "global using System; global using System.Collections.Generic; global using System.IO; global using System.Linq; global using System.Net.Http; global using System.Threading; global using System.Threading.Tasks;";

    private static readonly string[] Parameters =
    {
        "OperatonClient client", "Kthoms.Operaton.RestClient.Api.ITaskApi tasks", "Kthoms.Operaton.RestClient.Api.IDeploymentApi deployments",
        "Kthoms.Operaton.RestClient.Api.IProcessInstanceApi instances", "string id", "string password", "string token", "byte[] bytes", "DateTimeOffset due",
    };

    public static IReadOnlyList<string> Blocks { get; } = ReadBlocks();

    public static IEnumerable<object[]> Snippets() => Blocks.Select((_, i) => new object[] { i });

    private static List<string> ReadBlocks()
    {
        var readme = File.ReadAllText(Path.Combine(SourceModel.ExtensionFolder, "README.md"));
        return Regex.Matches(readme, "```csharp\\n(.*?)```", RegexOptions.Singleline).Select(m => m.Groups[1].Value).ToList();
    }

    /// <summary>
    /// What a reader's fresh project has: the shared framework (Microsoft.NETCore.App) and the package of this client with the one
    /// dependency "Installation" gets for them (Newtonsoft.Json), nothing of what the test project references (xunit, Roslyn, the example).
    /// </summary>
    private static IEnumerable<MetadataReference> References()
    {
        var framework = Path.GetDirectoryName(typeof(object).Assembly.Location)!;
        return ((string)AppContext.GetData("TRUSTED_PLATFORM_ASSEMBLIES")!).Split(Path.PathSeparator)
            .Where(path => string.Equals(Path.GetDirectoryName(path), framework, StringComparison.Ordinal))
            .Append(typeof(OperatonClient).Assembly.Location)
            .Append(typeof(Newtonsoft.Json.JsonConvert).Assembly.Location)
            .Distinct()
            .Select(path => MetadataReference.CreateFromFile(path));
    }

    internal static Assembly Compile(string source, bool program)
    {
        var parseOptions = new CSharpParseOptions(LanguageVersion.CSharp12);
        var tree = CSharpSyntaxTree.ParseText(source, parseOptions);
        var compilation = CSharpCompilation.Create(
            "snippet" + Guid.NewGuid().ToString("N"),
            new[] { tree, CSharpSyntaxTree.ParseText(ImplicitUsings, parseOptions) },
            References(),
            new CSharpCompilationOptions(program ? OutputKind.ConsoleApplication : OutputKind.DynamicallyLinkedLibrary, nullableContextOptions: NullableContextOptions.Enable));
        using var stream = new MemoryStream();
        var result = compilation.Emit(stream);
        Assert.True(result.Success, string.Join("\n", result.Diagnostics.Where(d => d.Severity == DiagnosticSeverity.Error).Select(d => d.ToString())) + "\n" + source);
        return Assembly.Load(stream.ToArray());
    }

    private static string Wrap(string snippet)
    {
        var declared = Regex.Matches(snippet, "\\bvar (\\w+) =").Select(m => m.Groups[1].Value).ToHashSet();
        var parameters = string.Join(", ", Parameters.Where(p => !declared.Contains(p.Split(' ')[^1])));
        return "using System; using System.Threading.Tasks; using Kthoms.Operaton.RestClient; using Kthoms.Operaton.RestClient.Api; using Kthoms.Operaton.RestClient.Model;\n"
            + "public static class Snippets { public static async Task Run(" + parameters + ") {\n" + snippet + "\n} }";
    }

    [Fact]
    public void TheReadmeHasTheSnippetsThisTestExpects() => Assert.True(Blocks.Count >= 7, "csharp blocks in the README: " + Blocks.Count);

    [Theory]
    [MemberData(nameof(Snippets))]
    public void ACSharpBlockOfTheReadmeCompiles(int index)
    {
        var block = Blocks[index];
        if (block.Contains("using Kthoms", StringComparison.Ordinal) && index == 0)
        {
            Compile(block, program: true); // the first program, a program of top-level statements
            return;
        }

        Compile(Wrap(block), program: false);
    }

    [Fact]
    [Trait("Category", "Integration")]
    public async Task TheFirstProgramOfTheReadmeRunsAgainstTheEngine()
    {
        const string readmeUrl = "http://localhost:8080/engine-rest";
        Assert.Contains(readmeUrl, Blocks[0], StringComparison.Ordinal); // else nothing is replaced, and another engine is called
        var program = Blocks[0].Replace(readmeUrl, Engine.Url, StringComparison.Ordinal); // no change in CI: its engine has this URL
        var assembly = Compile(program, program: true);
        var output = new StringWriter();
        var previous = Console.Out;
        Console.SetOut(output);
        try
        {
            var entry = assembly.EntryPoint!;
            var result = entry.Invoke(null, entry.GetParameters().Length == 0 ? null : new object[] { Array.Empty<string>() });
            if (result is Task task)
            {
                await task;
            }
        }
        finally
        {
            Console.SetOut(previous);
        }

        var lines = output.ToString().Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
        Assert.Matches("^deployed [0-9a-f-]{36}$", lines[0]);
        Assert.Matches("^task 'Say hello' \\([0-9a-f-]{36}\\)$", lines[1]);
        Assert.Matches("^500 RestException: Cannot complete task [0-9a-f-]{36}: Cannot find task with id [0-9a-f-]{36}: task is null$", lines[2]);
        Assert.Equal(3, lines.Length);
    }
}
