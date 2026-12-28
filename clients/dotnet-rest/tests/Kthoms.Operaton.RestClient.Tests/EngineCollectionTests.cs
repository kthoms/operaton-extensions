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

namespace Kthoms.Operaton.RestClient.Tests;

public class EngineCollectionTests
{
    private static bool IsMarked(IEnumerable<CustomAttributeData> attributes) =>
        attributes.Any(a => a.AttributeType == typeof(TraitAttribute)
            && a.ConstructorArguments.Count == 2
            && (string?)a.ConstructorArguments[0].Value == "Category" && (string?)a.ConstructorArguments[1].Value == "Integration");

    [Fact]
    public void EveryTestThatUsesTheEngineIsInTheOneCollectionWithoutParallelization()
    {
        var integration = typeof(EngineCollectionTests).Assembly.GetTypes()
            .Where(t => t.IsClass && (IsMarked(t.GetCustomAttributesData()) || t.GetMethods().Any(m => IsMarked(m.GetCustomAttributesData()))))
            .ToList();
        Assert.True(integration.Count >= 4, "found only " + string.Join(", ", integration.Select(t => t.Name)));
        Assert.All(integration, t => Assert.True(
            t.GetCustomAttributesData().Any(a => a.AttributeType == typeof(CollectionAttribute) && (string?)a.ConstructorArguments[0].Value == EngineCollection.Name),
            t.Name + " talks to the engine (Category=Integration) and must have [Collection(EngineCollection.Name)]"));

        var definition = typeof(EngineCollection).GetCustomAttributesData().Single(a => a.AttributeType == typeof(CollectionDefinitionAttribute));
        Assert.Equal(EngineCollection.Name, (string?)definition.ConstructorArguments[0].Value);
        Assert.True((bool)definition.NamedArguments.Single(n => n.MemberName == "DisableParallelization").TypedValue.Value!);
    }

    [Fact]
    public void AClassThatReadsTheEngineHasTheTraitAndTheCollection()
    {
        // a class that reads Engine.Client or Engine.Url without the trait would run in parallel, and fail where there is no engine
        var folder = Path.Combine(SourceModel.ExtensionFolder, "tests", "Kthoms.Operaton.RestClient.Tests");
        foreach (var file in Directory.GetFiles(folder, "*.cs").Where(f => !f.EndsWith("Engine.cs", StringComparison.Ordinal) && !f.EndsWith("EngineCollectionTests.cs", StringComparison.Ordinal)))
        {
            var text = File.ReadAllText(file);
            if (text.Contains("Engine.Client", StringComparison.Ordinal) || text.Contains("Engine.Url", StringComparison.Ordinal))
            {
                Assert.True(text.Contains("[Collection(EngineCollection.Name)]", StringComparison.Ordinal), file + " uses the engine without the collection");
            }
        }
    }
}
