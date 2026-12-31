# Copyright 2026 the Operaton Extensions contributors
# SPDX-License-Identifier: Apache-2.0
# frozen_string_literal: true

# Support ticket triage worker: classifies tickets, routes them to a team with a due date, and rejects
# spam with a BPMN error. The process model is ticket-triage.bpmn.
#
#   bundle exec ruby worker.rb
#
# Environment: OPERATON_URL, and for a protected REST API either OPERATON_USER and OPERATON_PASSWORD
# (basic authentication) or OPERATON_TOKEN (bearer token).

require "operaton/external_task_client"

module TicketTriage
  include Operaton::ExternalTaskClient

  TOPIC = "classify-ticket"
  SPAM_MARKERS = ["free money", "click here", "winner"].freeze
  # [keywords, team, base priority]
  RULES = [
    [%w[invoice refund payment charge], "billing", "normal"],
    [%w[crash error exception outage down], "engineering", "high"],
    [%w[password login account], "support", "normal"]
  ].freeze
  SLA_HOURS = { "urgent" => 2, "high" => 8, "normal" => 24 }.freeze

  # Classifies a ticket. Input variables: subject (String), body (String), customer (Json:
  # { "tier" => "gold", "email" => "..." }), receivedAt (Date). Output variables: team, priority,
  # slaHours (Integer), dueAt (Date), route (Json).
  def self.classify(task, service)
    subject = task.variables["subject"]
    # a data problem that retrying cannot fix: fail, with no retries left, so the engine opens an incident
    return service.handle_failure(error_message: "variable subject is missing", retries: 0) if subject.nil? || subject.strip.empty?

    text = "#{subject} #{task.variables['body']}".downcase
    raise BpmnError.new("SPAM", "ticket #{task.business_key} looks like spam", { spamReason: "marker found" }) if SPAM_MARKERS.any? { |m| text.include?(m) }

    customer = task.variables["customer"] || {}
    _, team, priority = RULES.find { |keywords, _, _| keywords.any? { |k| text.include?(k) } } || [nil, "support", "normal"]
    priority = "urgent" if customer["tier"] == "gold" && priority == "high"
    hours = SLA_HOURS.fetch(priority)
    received_at = task.variables["receivedAt"] || Time.now.utc
    service.complete(
      team: team, priority: priority, slaHours: hours, dueAt: received_at + (hours * 3600),
      route: { "team" => team, "notify" => customer["email"], "worker" => task.worker_id }
    )
  end

  # The authentication the environment asks for: nil (none), basic (OPERATON_USER and
  # OPERATON_PASSWORD, both required) or bearer (OPERATON_TOKEN). A half-set configuration fails at
  # start instead of as a 401 on the first poll.
  def self.auth_from_env(env = ENV)
    user = env.fetch("OPERATON_USER", "")
    token = env.fetch("OPERATON_TOKEN", "")
    raise ClientError, "set either OPERATON_USER and OPERATON_PASSWORD or OPERATON_TOKEN, not both" if !user.empty? && !token.empty?
    return Auth.bearer(token) unless token.empty?
    return nil if user.empty?

    password = env.fetch("OPERATON_PASSWORD", "")
    raise ClientError, "OPERATON_USER is set but OPERATON_PASSWORD is not" if password.empty?

    Auth.basic(user, password)
  end

  def self.build_client(url: ENV.fetch("OPERATON_URL", "http://localhost:8080/engine-rest"), **)
    auth = auth_from_env
    client = Client.new(base_url: url, auth: auth, max_tasks: 5, lock_duration: 60, async_response_timeout: 20, **)
    client.subscribe(TOPIC, method(:classify), variables: %w[subject body customer receivedAt], process_definition_key: "ticket-triage")
    client
  end
end

if $PROGRAM_NAME == __FILE__
  client = TicketTriage.build_client
  puts "classifying tickets of #{ENV.fetch('OPERATON_URL', 'http://localhost:8080/engine-rest')}; Ctrl-C to stop"
  client.run # SIGINT / SIGTERM: stop fetching, let the running handlers finish
end
