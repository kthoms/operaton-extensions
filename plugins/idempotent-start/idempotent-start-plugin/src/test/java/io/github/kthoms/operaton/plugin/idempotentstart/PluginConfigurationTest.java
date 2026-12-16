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
package io.github.kthoms.operaton.plugin.idempotentstart;

import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.REJECT;
import static io.github.kthoms.operaton.plugin.idempotentstart.DuplicateStartMode.RETURN_EXISTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.idempotentstart.Engines.OpenEngine;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.history.handler.DbHistoryEventHandler;

/** Rules, their text form, validation at startup and the table. */
class PluginConfigurationTest {

    @Test
    void patternsMatchWholeKeysWithStarAsWildcard() {
        StartRule rule = StartRule.of("order-*", REJECT);
        assertThat(rule.matches("order-intake")).isTrue();
        assertThat(rule.matches("order-")).isTrue();
        assertThat(rule.matches("an-order-intake")).isFalse();
        assertThat(rule.matches("ORDER-intake")).isFalse();
        assertThat(rule.matches(null)).isFalse();
        assertThat(StartRule.of("order.intake", REJECT).matches("orderXintake"))
                .as("a dot is literal")
                .isFalse();
        assertThat(StartRule.of("*", REJECT).matches("anything")).isTrue();
        assertThat(StartRule.of("a*b*c", REJECT).matches("a-b-c")).isTrue();
        assertThat(StartRule.of("exact", REJECT).matches("exact")).isTrue();
        assertThat(StartRule.of("exact", REJECT).matches("exactly")).isFalse();
    }

    @Test
    void theFirstMatchingRuleApplies() {
        StartRules rules =
                new StartRules(List.of(StartRule.of("order-intake", RETURN_EXISTING), StartRule.of("order-*", REJECT)));
        assertThat(rules.match("order-intake")).map(StartRule::mode).contains(RETURN_EXISTING);
        assertThat(rules.match("order-cancel")).map(StartRule::mode).contains(REJECT);
        assertThat(rules.match("invoice")).isEmpty();
    }

    @Test
    void rulesAreReadFromText() {
        assertThat(StartRule.parseAll(" order-intake = reject@PT24H ; invoice-*=Return-Existing,x=RETURN_EXISTING@P2D"))
                .containsExactly(
                        new StartRule("order-intake", REJECT, Duration.ofHours(24)),
                        new StartRule("invoice-*", RETURN_EXISTING, null),
                        new StartRule("x", RETURN_EXISTING, Duration.ofDays(2)));
    }

    @Test
    void invalidRuleTextIsRefusedWithTheRule() {
        assertThatThrownBy(() -> StartRule.parseAll(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("empty");
        assertThatThrownBy(() -> StartRule.parseAll("a=reject,,b=reject"))
                .hasMessage("the rules text 'a=reject,,b=reject' has an empty rule");
        assertThatThrownBy(() -> StartRule.parseAll("order-intake"))
                .hasMessage("the rule 'order-intake' has no '=': expected pattern=mode[@window]");
        assertThatThrownBy(() -> StartRule.parseAll("order-intake=ignore"))
                .hasMessage("unknown duplicate start mode 'ignore': expected reject or return-existing");
        assertThatThrownBy(() -> StartRule.parseAll("order-intake=reject@24h"))
                .hasMessageStartingWith("the finished window '24h' of the rule 'order-intake=reject@24h' is not an"
                        + " ISO-8601 duration");
        assertThatThrownBy(() -> StartRule.parseAll("=reject"))
                .hasMessageStartingWith("the definition key pattern '' is invalid");
    }

    @Test
    void invalidRulesAreRefused() {
        assertThatThrownBy(() -> StartRule.of(null, REJECT)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StartRule.of("order intake", REJECT)).hasMessageContaining("without blanks");
        assertThatThrownBy(() -> StartRule.of("order@x", REJECT)).hasMessageContaining("without = , ; @");
        assertThatThrownBy(() -> StartRule.of("order", null))
                .hasMessage("the rule for 'order' needs a mode: reject or return-existing");
        assertThatThrownBy(() -> new StartRule("order", REJECT, Duration.ZERO))
                .hasMessage("the finished window of the rule for 'order' must be a positive duration, was PT0S");
        assertThatThrownBy(() -> new StartRule("order", REJECT, Duration.ofMillis(-1)))
                .hasMessageContaining("must be a positive duration");
        assertThatThrownBy(() -> new StartRule("order", REJECT, StartRule.MAX_WINDOW.plusMillis(1)))
                .hasMessageContaining("must not be longer than PT876000H (100 years)");
        assertThat(new StartRule("order", REJECT, Duration.ofMillis(1)).finishedWindow())
                .isEqualTo(Duration.ofMillis(1));
        assertThat(new StartRule("order", REJECT, StartRule.MAX_WINDOW).finishedWindow())
                .isEqualTo(StartRule.MAX_WINDOW);
        assertThatThrownBy(() -> DuplicateStartMode.parse(null)).hasMessageContaining("needs a value");
        assertThatThrownBy(() -> new IdempotentStartPlugin().addRule(null)).hasMessage("a rule must not be null");
        assertThatThrownBy(() -> new IdempotentStartPlugin().setRules(null)).hasMessageContaining("must not be null");
    }

    @Test
    void aPatternConfiguredTwiceRefusesTheEngine() {
        IdempotentStartPlugin plugin =
                Engines.plugin(StartRule.of("order", REJECT), StartRule.of("order", RETURN_EXISTING));

        assertThatThrownBy(() -> Engines.open(plugin))
                .hasStackTraceContaining("the definition key pattern 'order' is configured twice");
    }

    @Test
    void aWindowWithoutHistoryRefusesTheEngine() {
        IdempotentStartPlugin plugin = Engines.plugin(new StartRule("order", REJECT, Duration.ofHours(1)));

        assertThatThrownBy(() -> Engines.open(plugin, c -> c.setHistory("none")))
                .isInstanceOf(IdempotentStartException.class)
                .hasMessageContaining("history level 'none' does not record them");
        assertThatThrownBy(() -> Engines.open(
                        Engines.plugin(new StartRule("order", REJECT, Duration.ofHours(1))),
                        c -> c.setEnableDefaultDbHistoryEventHandler(false)))
                .isInstanceOf(IdempotentStartException.class)
                .hasMessageContaining("enableDefaultDbHistoryEventHandler=false");
        // without a window, history "none" still refuses the engine: business key changes and migrations would not
        // be followed
        assertThatThrownBy(() -> Engines.open(Engines.plugin(StartRule.of("order", REJECT)), c -> c.setHistory("none")))
                .isInstanceOf(IdempotentStartException.class)
                .hasMessageContaining("history level 'none' does not produce them")
                .hasMessageContaining("allowUntrackedKeyChanges=true");
        // unless untracked changes are explicitly allowed
        IdempotentStartPlugin untracked = Engines.plugin(StartRule.of("order", REJECT));
        untracked.setAllowUntrackedKeyChanges(true);
        try (OpenEngine open = Engines.open(untracked, c -> c.setHistory("none"))) {
            Engines.deploy(open.engine(), Models.waiting("order"));
            open.engine().getRuntimeService().startProcessInstanceByKey("order", "1");
            assertThatThrownBy(() -> open.engine().getRuntimeService().startProcessInstanceByKey("order", "1"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        }
    }

    @Test
    void anExplicitHistoryEventHandlerRefusesTheEngineUnlessUntrackedChangesAreAllowed() {
        assertThatThrownBy(() -> Engines.open(
                        Engines.plugin(StartRule.of("order", REJECT)),
                        c -> c.setHistoryEventHandler(new DbHistoryEventHandler())))
                .isInstanceOf(IdempotentStartException.class)
                .hasMessageContaining("explicitly set historyEventHandler")
                .hasMessageContaining("customHistoryEventHandlers");
        IdempotentStartPlugin untracked = Engines.plugin(StartRule.of("order", REJECT));
        untracked.setAllowUntrackedKeyChanges(true);
        try (OpenEngine open = Engines.open(untracked, c -> c.setHistoryEventHandler(new DbHistoryEventHandler()))) {
            Engines.deploy(open.engine(), Models.waiting("order"));
            open.engine().getRuntimeService().startProcessInstanceByKey("order", "1");
            assertThatThrownBy(() -> open.engine().getRuntimeService().startProcessInstanceByKey("order", "1"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
        }
    }

    @Test
    void historyAutoIsCheckedAtTheFirstGuardedStart() {
        // with history "auto" the level is only known once the engine runs: the first guarded start checks it
        String url = Engines.h2Url();
        try (OpenEngine none = Engines.open(null, c -> {
            c.setJdbcUrl(url);
            c.setHistory("none");
        })) {
            assertThat(none.engine().getName()).isNotEmpty();
        }
        try (OpenEngine auto = Engines.open(Engines.plugin(StartRule.of("order", REJECT)), c -> {
            c.setJdbcUrl(url);
            c.setHistory("auto");
        })) {
            Engines.deploy(auto.engine(), Models.waiting("order"));
            assertThatThrownBy(() -> auto.engine().getRuntimeService().startProcessInstanceByKey("order", "1"))
                    .isInstanceOf(IdempotentStartException.class)
                    .hasMessageContaining("history level 'none' does not produce them");
        }
    }

    @Test
    void historyAutoIsCheckedWhenAWindowIsUsed() {
        // with history "auto" the level is only known once the engine runs: the first guarded start checks it
        String url = Engines.h2Url();
        try (OpenEngine none = Engines.open(null, c -> {
            c.setJdbcUrl(url);
            c.setHistory("none");
        })) {
            assertThat(none.engine().getName()).isNotEmpty();
        }
        IdempotentStartPlugin windowed = Engines.plugin(new StartRule("order", REJECT, Duration.ofHours(1)));
        windowed.setAllowUntrackedKeyChanges(true);
        try (OpenEngine auto = Engines.open(windowed, c -> {
            c.setJdbcUrl(url);
            c.setHistory("auto");
        })) {
            Engines.deploy(auto.engine(), Models.waiting("order"));
            assertThatThrownBy(() -> auto.engine().getRuntimeService().startProcessInstanceByKey("order", "1"))
                    .isInstanceOf(IdempotentStartException.class)
                    .hasMessageContaining("history level 'none' does not record them");
            assertThat(auto.engine()
                            .getRuntimeService()
                            .createProcessInstanceQuery()
                            .count())
                    .isZero();
        }
    }

    @Test
    void theEngineStartsWithoutRulesAndGuardsNothing() {
        try (OpenEngine open = Engines.open(new IdempotentStartPlugin())) {
            Engines.deploy(open.engine(), Models.waiting("order"));
            open.engine().getRuntimeService().startProcessInstanceByKey("order", "1");
            open.engine().getRuntimeService().startProcessInstanceByKey("order", "1");
            assertThat(open.engine()
                            .getRuntimeService()
                            .createProcessInstanceQuery()
                            .count())
                    .isEqualTo(2);
            assertThat(Engines.guardRows(open.engine())).isZero();
        }
    }

    @Test
    void registeringThePluginTwiceRefusesTheEngine() {
        assertThatThrownBy(() -> Engines.open(
                        Engines.plugin(StartRule.of("order", REJECT)),
                        c -> c.getProcessEnginePlugins().add(Engines.plugin(StartRule.of("order", REJECT)))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already registered with this engine");
        IdempotentStartPlugin shared = Engines.plugin(StartRule.of("order", REJECT));
        try (OpenEngine first = Engines.open(shared)) {
            assertThat(first.engine()).isNotNull();
            assertThatThrownBy(() -> Engines.open(shared))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("already registered with an engine");
        }
    }

    @Test
    void withCreationOffAMissingTableRefusesTheEngine() {
        IdempotentStartPlugin plugin = Engines.plugin(StartRule.of("order", REJECT));
        plugin.setCreateTable(false);

        assertThatThrownBy(() -> Engines.open(plugin))
                .isInstanceOf(IdempotentStartException.class)
                .hasMessageContaining("The idempotent start table OPR_IDEMPOTENT_START is missing or incompatible and"
                        + " creating it is switched off");
    }

    @Test
    void withCreationOffAnExistingTableIsUsedAndOneWithoutItsKeyIsRefused() {
        String url = Engines.h2Url();
        try (OpenEngine creating =
                Engines.open(Engines.plugin(StartRule.of("order", REJECT)), c -> c.setJdbcUrl(url))) {
            assertThat(Engines.guardRows(creating.engine())).isZero();
        }
        IdempotentStartPlugin plugin = Engines.plugin(StartRule.of("order", REJECT));
        plugin.setCreateTableEnabled(false);
        try (OpenEngine reusing = Engines.open(plugin, c -> c.setJdbcUrl(url))) {
            Engines.deploy(reusing.engine(), Models.waiting("order"));
            reusing.engine().getRuntimeService().startProcessInstanceByKey("order", "1");
            assertThat(Engines.guardRows(reusing.engine())).isEqualTo(1);
            Engines.sql(reusing.engine(), "ALTER TABLE " + GuardTable.NAME + " DROP PRIMARY KEY");
        }
        IdempotentStartPlugin again = Engines.plugin(StartRule.of("order", REJECT));
        assertThatThrownBy(() -> Engines.open(again, c -> c.setJdbcUrl(url)))
                .isInstanceOf(IdempotentStartException.class)
                .hasMessageContaining("has no primary key on (PROC_DEF_KEY_, BUSINESS_KEY_, TENANT_ID_)");
    }

    @Test
    void aTableOfAnotherShapeIsRefused() {
        String url = Engines.h2Url();
        try (OpenEngine plain = Engines.open(null, c -> c.setJdbcUrl(url))) {
            Engines.sql(plain.engine(), "CREATE TABLE " + GuardTable.NAME + " (ID_ VARCHAR(64))");
        }
        assertThatThrownBy(() -> Engines.open(Engines.plugin(StartRule.of("order", REJECT)), c -> c.setJdbcUrl(url)))
                .isInstanceOf(IdempotentStartException.class)
                .hasMessageContaining("exists but does not have the columns");
    }

    @Test
    void theTableFollowsTheEnginesSchemaQualifiedTablePrefix() {
        // the engine creates its tables in the connection's current schema; the prefix makes it query "GUARD.ACT_..."
        String url = "jdbc:h2:mem:idempotent-" + UUID.randomUUID()
                + ";DB_CLOSE_DELAY=-1;INIT=CREATE SCHEMA IF NOT EXISTS GUARD\\;SET SCHEMA GUARD";
        try (OpenEngine prefixed =
                Engines.open(Engines.plugin(new StartRule("order", REJECT, Duration.ofHours(1))), c -> {
                    c.setJdbcUrl(url);
                    c.setDatabaseSchema("GUARD");
                    c.setDatabaseTablePrefix("GUARD.");
                })) {
            ProcessEngine engine = prefixed.engine();
            Engines.deploy(engine, Models.waiting("order"), Models.straightThrough("quick"));
            engine.getRuntimeService().startProcessInstanceByKey("order", "1");
            assertThatThrownBy(() -> engine.getRuntimeService().startProcessInstanceByKey("order", "1"))
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
            assertThat(Engines.guardRows(engine)).isEqualTo(1);
        }
    }

    @Test
    void tenantsHaveTheirOwnBusinessKeys() {
        try (OpenEngine open = Engines.open(Engines.plugin(StartRule.of("order", REJECT)))) {
            ProcessEngine engine = open.engine();
            for (String tenant : List.of("acme", "globex")) {
                engine.getRepositoryService()
                        .createDeployment()
                        .tenantId(tenant)
                        .addModelInstance("order.bpmn", Models.waiting("order"))
                        .deploy();
            }
            Engines.deploy(engine, Models.waiting("order"));

            engine.getRuntimeService()
                    .createProcessInstanceByKey("order")
                    .processDefinitionTenantId("acme")
                    .businessKey("1")
                    .execute();
            engine.getRuntimeService()
                    .createProcessInstanceByKey("order")
                    .processDefinitionTenantId("globex")
                    .businessKey("1")
                    .execute();
            engine.getRuntimeService()
                    .createProcessInstanceByKey("order")
                    .processDefinitionWithoutTenantId()
                    .businessKey("1")
                    .execute();

            assertThatThrownBy(() -> engine.getRuntimeService()
                            .createProcessInstanceByKey("order")
                            .processDefinitionTenantId("acme")
                            .businessKey("1")
                            .execute())
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class)
                    .hasMessage("Duplicate start of process definition 'order' with business key '1' in tenant 'acme':"
                            + " the process instance "
                            + engine.getRuntimeService()
                                    .createProcessInstanceQuery()
                                    .tenantIdIn("acme")
                                    .singleResult()
                                    .getId()
                            + " is still running")
                    .extracting(e -> ((DuplicateProcessInstanceException) e).getTenantId())
                    .isEqualTo("acme");
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .createProcessInstanceByKey("order")
                            .processDefinitionWithoutTenantId()
                            .businessKey("1")
                            .execute())
                    .isExactlyInstanceOf(DuplicateProcessInstanceException.class);
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isEqualTo(3);
            assertThat(Engines.guardRows(engine)).isEqualTo(3);
        }
    }

    @Test
    void theRulesAreKeptInOrder() {
        IdempotentStartPlugin plugin = new IdempotentStartPlugin();
        plugin.addRule("b", REJECT);
        plugin.addRule("a", RETURN_EXISTING, Duration.ofMinutes(5));
        assertThat(plugin.getRules())
                .containsExactly(StartRule.of("b", REJECT), new StartRule("a", RETURN_EXISTING, Duration.ofMinutes(5)));
        plugin.setRulesText("c=reject");
        assertThat(plugin.getRules()).containsExactly(StartRule.of("c", REJECT));
    }
}
