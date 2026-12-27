/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.message;

import java.math.BigDecimal;

/**
 * A generated message.
 *
 * @param xml the message, UTF-8 encoded
 * @param messageId the message identification (GrpHdr/MsgId)
 * @param count the number of transactions
 * @param controlSum the sum of the amounts, two decimals
 */
public record GeneratedMessage(byte[] xml, String messageId, int count, BigDecimal controlSum) {}
