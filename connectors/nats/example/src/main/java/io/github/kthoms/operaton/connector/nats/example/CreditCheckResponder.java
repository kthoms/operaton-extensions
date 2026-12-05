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
package io.github.kthoms.operaton.connector.nats.example;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.nats.client.Connection;
import io.nats.client.Dispatcher;
import io.nats.client.Nats;
import io.nats.client.Options;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Stands in for the credit service on the other side of the subject {@code credit.check}: answers every request with
 * {@code APPROVED} (total up to 1000) or {@code DECLINED}. It has its own connection, as a separate service would.
 */
@Component
class CreditCheckResponder implements InitializingBean, DisposableBean {

    static final String SUBJECT = "credit.check";
    static final long LIMIT = 1000;

    private final String url;
    private final ObjectMapper mapper = new ObjectMapper();
    private Connection connection;

    CreditCheckResponder(@Value("${app.nats.url}") String url) {
        this.url = url;
    }

    @Override
    public void afterPropertiesSet() throws IOException, InterruptedException {
        connection = Nats.connect(new Options.Builder().server(url).build());
        Dispatcher dispatcher = connection.createDispatcher(request -> {
            try {
                JsonNode body = mapper.readTree(request.getData());
                String decision = body.get("total").asLong() <= LIMIT ? "APPROVED" : "DECLINED";
                connection.publish(request.getReplyTo(), decision.getBytes(StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {
                // no reply: the requester fails with its reply timeout, which is the loud signal
                throw new IllegalStateException("cannot answer the credit check request", e);
            }
        });
        dispatcher.subscribe(SUBJECT);
    }

    @Override
    public void destroy() throws InterruptedException {
        connection.close();
    }
}
