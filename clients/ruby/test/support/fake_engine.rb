# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

require "json"
require "webrick"

# A local HTTP server standing in for the engine's REST API in the unit tests. Routes answer with
# [status, body, headers]; every request is recorded.
class FakeEngine
  Recorded = Struct.new(:method, :path, :headers, :body) do
    def json = body.nil? || body.empty? ? nil : JSON.parse(body)
  end

  attr_reader :requests

  def initialize
    @requests = []
    @routes = []
    @lock = Mutex.new
    @server = WEBrick::HTTPServer.new(Port: 0, BindAddress: "127.0.0.1", Logger: WEBrick::Log.new(File::NULL), AccessLog: [])
    @server.mount_proc("/") { |req, res| handle(req, res) }
    @thread = Thread.new { @server.start }
    sleep 0.001 until @server.status == :Running # shutdown before start would leave the thread blocked
  end

  def url = "http://127.0.0.1:#{@server.listeners.first.addr[1]}/engine-rest"

  def stop
    @server.shutdown
    @thread.join
  end

  # Answers requests whose "METHOD path" matches +pattern+; the block receives the Recorded request and
  # returns [status, body, headers] (body: Hash/Array is sent as JSON, String as is, nil empty).
  def on(pattern, &block)
    @lock.synchronize { @routes.unshift([pattern, block]) }
  end

  def requests_to(pattern) = @lock.synchronize { @requests.select { |r| pattern === "#{r.method} #{r.path}" } }

  private

  def handle(req, res)
    recorded = Recorded.new(req.request_method, req.unparsed_uri.split("?").first, req.header.transform_values(&:first), req.body)
    route = @lock.synchronize do
      @requests << recorded
      @routes.find { |pattern, _| pattern === "#{recorded.method} #{recorded.path}" }
    end
    status, body, headers = route ? route[1].call(recorded) : [404, { "type" => "NotFound", "message" => "no route" }]
    res.status = status || 200
    (headers || {}).each { |k, v| res[k] = v }
    case body
    when nil then nil
    when String then res.body = body
    else
      res["Content-Type"] = "application/json"
      res.body = JSON.generate(body)
    end
  end
end

# An external task as the engine sends it.
def wire_task(overrides = {})
  {
    "id" => "task-1", "topicName" => "topic-a", "workerId" => "w", "retries" => nil, "priority" => 0,
    "lockExpirationTime" => "2030-01-01T00:00:00.000+0000", "activityId" => "act", "activityInstanceId" => "act:1",
    "executionId" => "exec-1", "processDefinitionId" => "pd:1:1", "processDefinitionKey" => "pd",
    "processDefinitionVersionTag" => nil, "processInstanceId" => "pi-1", "tenantId" => nil, "businessKey" => "bk",
    "errorMessage" => nil, "errorDetails" => nil, "suspended" => false, "createTime" => "2030-01-01T00:00:00.000+0000",
    "extensionProperties" => {}, "variables" => {}
  }.merge(overrides)
end
