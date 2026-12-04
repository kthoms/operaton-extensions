/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
/**
 * RabbitMQ (AMQP 0-9-1) integration for Operaton: the {@link io.github.kthoms.operaton.connector.amqp.AmqpConnectorPlugin
 * engine plugin} that wires the named brokers, the {@code amqp-publish} connector, the delegate and the inbound
 * consumers. The sub-packages hold the connections ({@code broker}), the outbound side ({@code publisher},
 * {@code connector}) and the inbound side ({@code consumer}); {@code internal} is not API.
 */
package io.github.kthoms.operaton.connector.amqp;
