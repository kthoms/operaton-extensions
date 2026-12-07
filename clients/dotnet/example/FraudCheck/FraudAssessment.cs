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

using System;
using System.Collections.Generic;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Extensions.Logging;

namespace Kthoms.Operaton.ExternalTaskClient.Examples.FraudCheck;

/// <summary>The business logic of the example: scores a transaction and decides whether to block it.</summary>
public static class FraudAssessment
{
    public const string Topic = "fraud-check";

    /// <summary>The BPMN error code caught by the error boundary event of the model.</summary>
    public const string FraudSuspected = "FRAUD_SUSPECTED";

    /// <summary>Risk score at or above which a transaction is blocked.</summary>
    public const int BlockThreshold = 80;

    private static readonly HashSet<string> HighRiskCountries = ["KP", "IR", "SY"];

    /// <summary>Larger amounts and high-risk countries score higher.</summary>
    public static int RiskScore(double amount, string country)
    {
        var score = 0;
        if (amount > 10_000)
        {
            score += 50;
        }
        else if (amount > 1_000)
        {
            score += 20;
        }

        if (HighRiskCountries.Contains(country))
        {
            score += 40;
        }

        return score;
    }

    /// <summary>
    /// Assesses the task's transaction (<c>amount</c> Double and <c>country</c> String): a missing or mistyped variable is a
    /// technical failure (retried, then an incident), a score at or above <see cref="BlockThreshold"/> a BPMN error,
    /// otherwise the task completes with <c>riskScore</c> (Integer) and <c>decision</c> (String).
    /// </summary>
    public static async Task HandleAsync(ExternalTask task, ITaskService service, ILogger logger, CancellationToken cancellationToken)
    {
        var amount = task.GetVariable("amount").AsDouble();
        var country = task.GetVariable("country").AsString() ?? throw new InvalidOperationException("variable 'country' is null");
        var score = RiskScore(amount, country);
        logger.LogInformation("transaction {BusinessKey}: {Amount} from {Country} scores {Score}", task.BusinessKey, amount, country, score);

        if (score >= BlockThreshold)
        {
            throw new BpmnErrorException(
                FraudSuspected,
                $"risk score {score} for {amount} from {country}",
                new Dictionary<string, Variable> { ["riskScore"] = Variable.Of(score) });
        }

        await service.CompleteAsync(
            new Dictionary<string, Variable> { ["riskScore"] = Variable.Of(score), ["decision"] = Variable.Of("approved") },
            cancellationToken: cancellationToken);
    }
}
