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

namespace Kthoms.Operaton.RestClient.Tests;

/// <summary>Path parameters, for every generated operation that has one.</summary>
public class PathTests
{
    private static readonly string[] Hostile = { "a/b c?d#e%f ü", "x%2Fy", "%2E%2E", "a/../b", "{id}", "..x", "x.." };

    private static Type Interface(Operation operation, string suffix = "") =>
        typeof(OperatonClient).Assembly.GetType("Kthoms.Operaton.RestClient.Api.I" + operation.Api + suffix)
        ?? throw new InvalidOperationException("no interface for " + operation.Api);

    private static IEnumerable<(Operation Operation, MethodInfo Method)> Methods() =>
        SourceModel.Operations.Select(o => (o, Interface(o, "Async").GetMethod(o.Name + "Async")
            ?? throw new InvalidOperationException("no method " + o.Name + "Async in " + o.Api)));

    private static object ApiFor(OperatonClient client, Operation operation) =>
        typeof(OperatonClient).GetMethod(nameof(OperatonClient.Api))!.MakeGenericMethod(Interface(operation)).Invoke(client, null)!;

    private static object?[] Arguments(MethodInfo method, string text) =>
        method.GetParameters().Select(p =>
            p.ParameterType == typeof(string) ? text
            : p.ParameterType == typeof(CancellationToken) ? default(CancellationToken)
            : p.ParameterType.IsValueType ? (Nullable.GetUnderlyingType(p.ParameterType) is null ? Activator.CreateInstance(p.ParameterType) : null)
            : p.ParameterType == typeof(Kthoms.Operaton.RestClient.Client.FileParameter) ? OperatonFile.FromText("a.txt", "x")
            : p.ParameterType.IsGenericType || p.ParameterType == typeof(object) ? null
            : System.Runtime.CompilerServices.RuntimeHelpers.GetUninitializedObject(p.ParameterType)).ToArray();

    private static async Task<Exception?> Invoke(object api, MethodInfo method, string text)
    {
        try
        {
            await (Task)method.Invoke(api, Arguments(method, text))!;
            return null;
        }
        catch (Exception e)
        {
            return Helpers.Unwrap(e);
        }
    }

    [Fact]
    public async Task EveryRequiredReferenceParameterOfEveryOperationThatIsNullIsRefusedBeforeASend()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        var swept = 0;
        foreach (var (operation, method) in Methods())
        {
            var api = ApiFor(client, operation);
            var parameters = method.GetParameters();
            for (var i = 0; i < parameters.Length; i++)
            {
                var parameter = parameters[i];
                if (parameter.HasDefaultValue || parameter.ParameterType.IsValueType)
                {
                    continue;
                }

                var arguments = Arguments(method, "x");
                arguments[i] = null;
                var before = stub.Requests.Count;
                Exception? error = null;
                try
                {
                    await (Task)method.Invoke(api, arguments)!;
                }
                catch (Exception e)
                {
                    error = Helpers.Unwrap(e);
                }

                Assert.True(error is ArgumentNullException, operation.Api + "." + operation.Name + " with a null " + parameter.Name + ": " + error);
                Assert.Equal(before, stub.Requests.Count);
                swept++;
            }
        }

        Assert.Equal(RequiredReferenceParameters, swept);

        // a required parameter of a value type cannot be left out; there is one, and 0 is a real resource type for it
        var valueTypes = Methods()
            .SelectMany(m => m.Method.GetParameters().Where(p => !p.HasDefaultValue && p.ParameterType.IsValueType).Select(p => m.Operation.Api + "." + m.Operation.Name + "." + p.Name))
            .ToList();
        Assert.Equal(new[] { "AuthorizationApi.IsUserAuthorized.resourceType" }, valueTypes);
    }

    /// <summary>The required parameters of reference type in the 399 operations of the pinned document (path and query strings, required bodies).</summary>
    private const int RequiredReferenceParameters = 297;

    [Fact]
    public async Task EmptyDotAndDotDotArePathParametersRefusedBeforeASendForEveryOperationWithOne()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        var refused = 0;
        foreach (var (operation, method) in Methods())
        {
            var api = ApiFor(client, operation);
            foreach (var value in new[] { "..", ".", string.Empty })
            {
                var before = stub.Requests.Count;
                var error = await Invoke(api, method, value);
                if (operation.HasPathParameters)
                {
                    Assert.True(error is ArgumentException && error.Message.Contains("path parameter", StringComparison.Ordinal) || error is Kthoms.Operaton.RestClient.Client.ApiException { ErrorCode: 400 },
                        operation.Api + "." + operation.Name + " with '" + value + "': " + error);
                    Assert.Equal(before, stub.Requests.Count);
                    refused++;
                }
                else
                {
                    foreach (var request in stub.Requests.Skip(before))
                    {
                        Assert.DoesNotContain(request.Path.Split('/'), segment => segment is "." or "..");
                    }
                }
            }
        }

        Assert.True(refused >= 3 * SourceModel.Operations.Count(o => o.HasPathParameters));
        Assert.True(SourceModel.Operations.Count(o => o.HasPathParameters) > 150);
    }

    [Fact]
    public async Task EveryOtherCharacterStaysInItsOneSegmentForEveryOperationWithAPathParameter()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        var templates = SourceModel.Operations.Select(o => o.Template).Distinct().ToDictionary(
            t => t,
            t => new Regex("^/engine-rest" + Regex.Replace(Regex.Escape(t), @"\\\{[^}]+\}", "[^/]+") + "$"));
        var checkedOperations = 0;
        foreach (var hostile in Hostile)
        {
            foreach (var (operation, method) in Methods().Where(m => m.Operation.HasPathParameters))
            {
                var api = ApiFor(client, operation);
                var before = stub.Requests.Count;
                var error = await Invoke(api, method, hostile);
                var sent = stub.Requests.Skip(before).ToList();
                Assert.True(sent.Count == 1, operation.Api + "." + operation.Name + " sent " + sent.Count + " requests with '" + hostile + "': " + error);
                var request = Assert.Single(sent);
                Assert.True(templates[operation.Template].IsMatch(request.Path), operation.Name + " sent " + request.Path + " for " + operation.Template + " with '" + hostile + "'");
                Assert.DoesNotContain(request.Path.Split('/'), segment => segment is "." or "..");
                Assert.Equal(operation.Verb, request.Method);
                checkedOperations++;
            }
        }

        Assert.Equal(Hostile.Length * SourceModel.Operations.Count(o => o.HasPathParameters), checkedOperations);
    }

    [Fact]
    public async Task APathParameterIsOneEncodedSegment()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        await client.Api<Kthoms.Operaton.RestClient.Api.IProcessInstanceApi>().DeleteProcessInstanceVariableAsync("id/1", "a b?c#d%e/ü");
        Assert.Equal("/engine-rest/process-instance/id%2F1/variables/a%20b%3Fc%23d%25e%2F%C3%BC", stub.Requests.Single().Path);
        Assert.Equal("DELETE", stub.Requests.Single().Method);
    }

    [Fact]
    public async Task TheDeleteOfAVariableCannotBecomeTheDeleteOfTheInstance()
    {
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<ArgumentException>(() => client.Api<Kthoms.Operaton.RestClient.Api.IProcessInstanceApi>().DeleteProcessInstanceVariableAsync("1", ".."));
        Assert.Contains("dot segment", e.Message, StringComparison.Ordinal);
        Assert.Empty(stub.Requests);
    }

    [Fact]
    public void TheSynchronousMethodsRefuseDotSegmentsAndKeepHostileCharactersInOneSegmentToo()
    {
        // the synchronous methods share the one path code with the asynchronous ones; this keeps it so after the next generator update
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        var checkedOperations = 0;
        foreach (var operation in SourceModel.Operations.Where(o => o.HasPathParameters))
        {
            var method = Interface(operation, "Sync").GetMethod(operation.Name) ?? throw new InvalidOperationException("no synchronous method " + operation.Name);
            var api = ApiFor(client, operation);
            foreach (var value in new[] { "..", ".", string.Empty })
            {
                var before = stub.Requests.Count;
                var error = Assert.ThrowsAny<Exception>(() => Call(api, method, value));
                Assert.True(error is ArgumentException || error is Kthoms.Operaton.RestClient.Client.ApiException { ErrorCode: 400 }, operation.Name + ": " + error);
                Assert.Equal(before, stub.Requests.Count);
            }

            var sentBefore = stub.Requests.Count;
            try
            {
                Call(api, method, "a/b c?d#e%f ü");
            }
            catch (Exception e) when (e is Kthoms.Operaton.RestClient.Client.ApiException)
            {
                // an error of the stub's empty answer for a typed result: the request is what is checked
            }

            var request = Assert.Single(stub.Requests.Skip(sentBefore));
            Assert.Matches(new Regex("^/engine-rest" + Regex.Replace(Regex.Escape(operation.Template), @"\\\{[^}]+\}", "[^/]+") + "$"), request.Path);
            checkedOperations++;
        }

        Assert.Equal(SourceModel.Operations.Count(o => o.HasPathParameters), checkedOperations);
    }

    private static void Call(object api, MethodInfo method, string text)
    {
        try
        {
            method.Invoke(api, Arguments(method, text));
        }
        catch (TargetInvocationException e)
        {
            throw e.InnerException!;
        }
    }

    [Fact]
    public async Task ARequiredParameterThatIsNullIsAnArgumentExceptionBeforeAnyRequest()
    {
        // one kind of exception for "refused before a request": catching ApiException means the engine answered
        using var stub = new StubServer();
        using var client = Helpers.Client(stub);
        var e = await Assert.ThrowsAsync<ArgumentNullException>(() => client.Api<Kthoms.Operaton.RestClient.Api.ITaskApi>().GetTaskAsync(null!));
        Assert.Equal("id", e.ParamName);
        Assert.Empty(stub.Requests);
    }
}
