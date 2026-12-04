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

/**
 * No reply arrived on the temporary queue of a request within the timeout. The request was sent and may still be
 * processed by the responder.
 */
public class JmsReplyTimeoutException extends JmsDeliveryException {

    private static final long serialVersionUID = 1L;

    public JmsReplyTimeoutException(String message) {
        super(message);
    }
}
