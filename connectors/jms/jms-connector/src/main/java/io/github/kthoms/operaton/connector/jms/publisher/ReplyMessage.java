/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.jms.publisher;

import java.util.Map;

/**
 * The reply to a request.
 *
 * @param body the text of a {@code TextMessage}, the bytes of a {@code BytesMessage}, the entries of a
 *     {@code MapMessage}
 * @param properties all message properties of the reply
 * @param messageId the {@code JMSMessageID} of the reply
 * @param correlationId the {@code JMSCorrelationID} of the reply, may be {@code null}
 * @param jmsType the {@code JMSType} of the reply, may be {@code null}
 */
public record ReplyMessage(
        Object body, Map<String, Object> properties, String messageId, String correlationId, String jmsType) {}
