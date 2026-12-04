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
package io.github.kthoms.operaton.connector.nats.publisher;

import java.util.Map;

/**
 * The reply to a request.
 *
 * @param body {@code String} (strict UTF-8) or {@code byte[]}, depending on the request's {@code replyFormat}
 * @param headers the reply headers; several values of one header joined with a comma
 * @param subject the subject the reply was published on (an inbox of the requester)
 */
public record ReplyMessage(Object body, Map<String, String> headers, String subject) {}
