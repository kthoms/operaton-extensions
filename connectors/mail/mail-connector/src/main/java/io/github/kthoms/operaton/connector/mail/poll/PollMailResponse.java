/* Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-mail (Apache-2.0)
 */
package io.github.kthoms.operaton.connector.mail.poll;

import io.github.kthoms.operaton.connector.mail.dto.Mail;
import java.util.List;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** Response of {@code mail-poll}: output parameters {@code mails} (list of {@link Mail}) and {@code count}. */
public class PollMailResponse extends AbstractConnectorResponse {

    public static final String PARAM_MAILS = "mails";
    public static final String PARAM_COUNT = "count";

    protected final List<Mail> messages;

    public PollMailResponse(List<Mail> messages) {
        this.messages = List.copyOf(messages);
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.put(PARAM_MAILS, new java.util.ArrayList<>(messages));
        responseParameters.put(PARAM_COUNT, messages.size());
    }

    public List<Mail> getMails() {
        return getResponseParameter(PARAM_MAILS);
    }

    @Override
    public String toString() {
        return "PollMailResponse [count=" + messages.size() + "]";
    }
}
