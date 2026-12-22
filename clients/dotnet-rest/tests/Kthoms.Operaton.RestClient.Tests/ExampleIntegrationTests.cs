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

using Kthoms.Operaton.RestClient.Examples.ExpenseApproval;

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>Runs the example (example/ExpenseApproval) against the engine, as the README of the example describes it.</summary>
[Collection(EngineCollection.Name)]
[Trait("Category", "Integration")]
public class ExampleIntegrationTests
{
    [Fact]
    public async Task TheExpenseApprovalExampleRunsAndTellsWhatItDid()
    {
        var log = new List<string>();
        var result = await ExpenseApprovalScenario.RunAsync(Engine.Client, log.Add);

        Assert.Equal(new string?[] { "EXP-1001" }, result.DueSoon);
        Assert.Equal(new[] { "Expense paid", "Expense rejected" }, result.Expenses.Select(e => e.EndedIn));
        Assert.All(result.Expenses, e => Assert.Equal("COMPLETED", e.State));
        Assert.Equal("Alice", result.Expenses[0].Variables["employee"]);
        Assert.Equal(89.9, result.Expenses[0].Variables["amount"]);
        Assert.Equal(true, result.Expenses[0].Variables["approved"]);
        Assert.Equal(false, result.Expenses[1].Variables["approved"]);
        Assert.Equal(500, result.ErrorStatus);
        Assert.Equal("RestException", result.ErrorType);
        Assert.Contains("Cannot find task", result.ErrorMessage, StringComparison.Ordinal);
        Assert.Equal(4, log.Count);

        await Engine.Client.Api<Kthoms.Operaton.RestClient.Api.IDeploymentApi>().DeleteDeploymentAsync(result.DeploymentId, cascade: true);
    }
}
