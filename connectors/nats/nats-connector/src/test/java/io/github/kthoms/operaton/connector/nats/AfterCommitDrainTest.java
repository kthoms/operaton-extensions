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
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Closing the plugin drains the sender threads: every message that was queued is stored by the server before
 * {@code close()} returns, and a closed plugin refuses further use.
 */
class AfterCommitDrainTest {

    static final List<String> FAILED = new CopyOnWriteArrayList<>();
    static final NatsConnectorPlugin PLUGIN = plugin();

    @RegisterExtension
    static ProcessEngineExtension engine = EngineSupport.engine(PLUGIN);

    private static NatsConnectorPlugin plugin() {
        NatsConnectorPlugin plugin = EngineSupport.plugin();
        plugin.setAfterCommitThreads(1);
        plugin.setDeliveryFailureHandler((message, failure) -> FAILED.add(message.subject()));
        return plugin;
    }

    @Test
    void closeWaitsForTheQueuedMessagesAndThenTheClosedPluginRefusesUse() {
        String subject = NatsTestServer.unique("drain");
        String stream = NatsTestServer.createStream("drain", subject + ".>");

        var publisher = PLUGIN.getServers().get("main").publisher();
        // one command, 40 messages: the commit only queues them
        engine.getProcessEngineConfiguration().getCommandExecutorTxRequired().execute(commandContext -> {
            for (int i = 0; i < 40; i++) {
                PLUGIN.getServers()
                        .get("main")
                        .publisher()
                        .sendAfterCommit(OutboundMessage.builder(subject + ".m" + i)
                                .text("x")
                                .jetStream(true)
                                .build());
            }
            return null;
        });
        PLUGIN.close();

        // close() returned: the sender threads delivered everything they had accepted
        assertThat(NatsTestServer.messages(stream)).isEqualTo(40);
        assertThat(FAILED).isEmpty();
        // a handle handed out before close() refuses later messages in the command, before it commits
        assertThatThrownBy(() -> engine.getProcessEngineConfiguration()
                        .getCommandExecutorTxRequired()
                        .execute(commandContext -> {
                            publisher.sendAfterCommit(OutboundMessage.builder(subject + ".late")
                                    .text("x")
                                    .jetStream(true)
                                    .build());
                            return null;
                        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        assertThat(NatsTestServer.messages(stream)).isEqualTo(40);
        assertThatThrownBy(PLUGIN::getServers)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
        assertThatThrownBy(PLUGIN::getPublishDelegate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closed");
    }
}
