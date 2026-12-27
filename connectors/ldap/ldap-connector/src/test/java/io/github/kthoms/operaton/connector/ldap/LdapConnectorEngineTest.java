/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unboundid.ldap.sdk.Entry;
import com.unboundid.ldap.sdk.LDAPException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableUpdate;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.connect.Connectors;

/** The connectors run from BPMN in an embedded engine against an in-memory directory. */
class LdapConnectorEngineTest {

    static final String ALICE = "uid=alice,ou=people,dc=example,dc=org";
    static final InMemoryDirectory DIRECTORY = new InMemoryDirectory();
    static LdapConnectorPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration -> plugin = EngineTestSupport.install(
                    configuration, Map.of(LdapConnectionRegistry.DEFAULT_NAME, DIRECTORY.properties())))
            .build();

    @AfterAll
    static void tearDown() {
        plugin.close();
        DIRECTORY.close();
    }

    @BeforeEach
    void restoreSeed() {
        DIRECTORY.reset();
    }

    private ProcessInstance start(String key, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(key, variables);
    }

    private Object variable(ProcessInstance instance, String name) {
        return engine.getRuntimeService().getVariable(instance.getId(), name);
    }

    private boolean endedAt(ProcessInstance instance, String activityId) {
        return engine.getHistoryService()
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId(activityId)
                        .count()
                == 1;
    }

    private Entry stored(String dn) throws LDAPException {
        return DIRECTORY.server().getEntry(dn);
    }

    @Test
    void connectorsAreRegisteredThroughTheServiceLoader() {
        for (String id :
                List.of("ldap-search", "ldap-read", "ldap-add", "ldap-modify", "ldap-delete", "ldap-authenticate")) {
            assertThat(Connectors.getConnector(id).getId()).isEqualTo(id);
        }
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void searchReturnsOneEntryWithSingleValuesFlattened() {
        ProcessInstance instance = start("search-one", Map.of("uid", "alice"));

        @SuppressWarnings("unchecked")
        Map<String, Object> entry = (Map<String, Object>) variable(instance, "entry");
        assertThat(entry)
                .containsEntry("dn", ALICE)
                .containsEntry("uid", "alice")
                .containsEntry("cn", "Alice Anderson")
                .containsEntry("mail", List.of("alice@example.org", "a.anderson@example.org"));
        assertThat(variable(instance, "count")).isEqualTo(1);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void aFilterValueCannotInjectFilterSyntax() {
        ProcessInstance instance = start("search-one", Map.of("uid", "*)(uid=*"));

        assertThat(variable(instance, "entry")).isNull();
        assertThat(variable(instance, "count")).isEqualTo(0);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void aWildcardInAValueMatchesOnlyTheLiteralText() {
        ProcessInstance instance = start("search-one", Map.of("uid", "a*"));

        assertThat(variable(instance, "count")).isEqualTo(0);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void searchListsEntriesOfOneLevel() {
        ProcessInstance instance = start("search-list", Map.of());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> people = (List<Map<String, Object>>) variable(instance, "people");
        assertThat(people)
                .extracting(p -> p.get("uid"))
                .containsExactlyInAnyOrder(List.of("alice"), List.of("bob"), List.of("carol"));
        assertThat(variable(instance, "count")).isEqualTo(3);
        assertThat(variable(instance, "truncated")).isEqualTo(false);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void exceedingTheSizeLimitFailsUnlessTruncateIsSet() {
        assertThatThrownBy(() -> start("search-limited", Map.of("truncate", false)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("more than 2 entries");

        ProcessInstance instance = start("search-limited", Map.of("truncate", true));

        assertThat((List<?>) variable(instance, "people")).hasSize(2);
        assertThat(variable(instance, "truncated")).isEqualTo(true);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void emptySearchCanBeModelledAsBpmnError() {
        ProcessInstance instance = start("search-not-found", Map.of("uid", "nobody"));

        assertThat(instance.isEnded()).isTrue();
        assertThat(endedAt(instance, "search-not-found-endError")).isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void readReturnsTheEntry() {
        ProcessInstance instance = start("read-entry", Map.of("dn", ALICE, "allowMissing", false));

        @SuppressWarnings("unchecked")
        Map<String, Object> entry = (Map<String, Object>) variable(instance, "entry");
        assertThat(entry)
                .containsEntry("dn", ALICE)
                .containsEntry("uid", "alice")
                .doesNotContainKey("mail");
        assertThat(variable(instance, "found")).isEqualTo(true);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void readOfAMissingEntryFailsUnlessAllowed() {
        String missing = "uid=nobody,ou=people,dc=example,dc=org";

        assertThatThrownBy(() -> start("read-entry", Map.of("dn", missing, "allowMissing", false)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("does not exist");

        ProcessInstance instance = start("read-entry", Map.of("dn", missing, "allowMissing", true));
        assertThat(variable(instance, "entry")).isNull();
        assertThat(variable(instance, "found")).isEqualTo(false);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void readOfAMissingEntryCanBeModelledAsBpmnError() {
        ProcessInstance instance = start("read-not-found", Map.of("dn", "uid=nobody,ou=people,dc=example,dc=org"));

        assertThat(endedAt(instance, "read-not-found-endError")).isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void addCreatesTheEntry() throws LDAPException {
        String dn = "uid=erin,ou=people,dc=example,dc=org";

        start(
                "add-entry",
                Map.of("dn", dn, "uid", "erin", "cn", "Erin Evans", "sn", "Evans", "mail", "erin@example.org"));

        Entry erin = stored(dn);
        assertThat(erin).isNotNull();
        assertThat(erin.getAttributeValue("cn")).isEqualTo("Erin Evans");
        assertThat(erin.getAttributeValue("mail")).isEqualTo("erin@example.org");
        assertThat(erin.getAttributeValues("objectClass")).contains("inetOrgPerson");
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void addOfAnExistingEntryCanBeModelledAsBpmnError() {
        ProcessInstance instance = start(
                "add-entry",
                Map.of("dn", ALICE, "uid", "alice", "cn", "Alice", "sn", "Anderson", "mail", "x@example.org"));

        assertThat(endedAt(instance, "add-entry-endError")).isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void modifyAppliesAddReplaceAndRemove() throws LDAPException {
        ProcessInstance instance = start(
                "modify-shorthand", Map.of("dn", ALICE, "newMail", "alice.new@example.org", "description", "Engineer"));

        assertThat(variable(instance, "modified")).isEqualTo(true);
        Entry alice = stored(ALICE);
        assertThat(alice.getAttributeValues("mail"))
                .containsExactlyInAnyOrder("alice@example.org", "a.anderson@example.org", "alice.new@example.org");
        assertThat(alice.getAttributeValue("description")).isEqualTo("Engineer");
        assertThat(alice.hasAttribute("telephoneNumber")).isFalse();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void modifyAcceptsAListOfModifications() throws LDAPException {
        List<Map<String, Object>> modifications = List.of(
                Map.of("operation", "remove", "attribute", "mail", "values", List.of("a.anderson@example.org")),
                Map.of("operation", "replace", "attribute", "cn", "values", "Alice A."));

        start("modify-list", Map.of("dn", ALICE, "modifications", modifications));

        Entry alice = stored(ALICE);
        assertThat(alice.getAttributeValues("mail")).containsExactly("alice@example.org");
        assertThat(alice.getAttributeValue("cn")).isEqualTo("Alice A.");
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void modifyOfAMissingEntryCanBeModelledAsBpmnError() {
        ProcessInstance instance = start(
                "modify-list",
                Map.of(
                        "dn",
                        "uid=nobody,ou=people,dc=example,dc=org",
                        "modifications",
                        List.of(Map.of("operation", "replace", "attribute", "cn", "values", "x"))));

        assertThat(endedAt(instance, "modify-list-endError")).isTrue();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void deleteRemovesTheEntry() throws LDAPException {
        ProcessInstance instance = start(
                "delete-entry",
                Map.of("dn", "uid=bob,ou=people,dc=example,dc=org", "recursive", false, "allowMissing", false));

        assertThat(variable(instance, "deleted")).isEqualTo(true);
        assertThat(stored("uid=bob,ou=people,dc=example,dc=org")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void deleteOfAnEntryWithChildrenNeedsRecursive() throws LDAPException {
        String contractors = "ou=contractors,ou=people,dc=example,dc=org";

        assertThatThrownBy(() ->
                        start("delete-entry", Map.of("dn", contractors, "recursive", false, "allowMissing", false)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("has children");
        assertThat(stored(contractors)).isNotNull();

        start("delete-entry", Map.of("dn", contractors, "recursive", true, "allowMissing", false));

        assertThat(stored(contractors)).isNull();
        assertThat(stored("uid=dave," + contractors)).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void deleteOfAMissingEntryFailsUnlessAllowed() {
        String missing = "uid=nobody,ou=people,dc=example,dc=org";

        assertThatThrownBy(
                        () -> start("delete-entry", Map.of("dn", missing, "recursive", false, "allowMissing", false)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("does not exist");

        ProcessInstance instance =
                start("delete-entry", Map.of("dn", missing, "recursive", false, "allowMissing", true));
        assertThat(variable(instance, "deleted")).isEqualTo(false);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void authenticateChecksThePasswordOfADn() {
        assertThat(variable(start("authenticate-dn", Map.of("dn", ALICE, "password", "alice-secret")), "authenticated"))
                .isEqualTo(true);
        assertThat(variable(start("authenticate-dn", Map.of("dn", ALICE, "password", "wrong")), "authenticated"))
                .isEqualTo(false);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void authenticateFindsTheUserByFilter() {
        ProcessInstance ok = start("authenticate-filter", Map.of("login", "carol", "password", "carol-secret"));
        assertThat(variable(ok, "authenticated")).isEqualTo(true);
        assertThat(variable(ok, "userDn")).isEqualTo("uid=carol,ou=people,dc=example,dc=org");

        ProcessInstance unknown = start("authenticate-filter", Map.of("login", "nobody", "password", "x"));
        assertThat(variable(unknown, "authenticated")).isEqualTo(false);
        assertThat(variable(unknown, "userDn")).isNull();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void anEmptyPasswordIsRejectedInsteadOfBindingAnonymously() {
        assertThatThrownBy(() -> start("authenticate-dn", Map.of("dn", ALICE, "password", "")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("anonymously");
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void anUnknownConnectionFailsTheTask() {
        assertThatThrownBy(() -> start("unknown-connection", Map.of()))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("Unknown LDAP connection 'nope'");
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void ldapWritesAreNotPartOfTheEngineTransaction() throws LDAPException {
        assertThatThrownBy(() -> start("add-then-fail", Map.of())).isInstanceOf(RuntimeException.class);

        // the engine rolled back (no instance), the directory write stays: LDAP is not transactional
        assertThat(engine.getRuntimeService()
                        .createProcessInstanceQuery()
                        .processDefinitionKey("add-then-fail")
                        .count())
                .isZero();
        assertThat(stored("uid=ghost,ou=people,dc=example,dc=org")).isNotNull();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void aMalformedModificationDoesNotPutThePasswordIntoTheIncidentMessage() {
        List<Map<String, Object>> modifications = List.of(Map.of("attribute", "userPassword", "values", "s3cret-new"));

        assertThatThrownBy(() -> start("modify-list", Map.of("dn", ALICE, "modifications", modifications)))
                .isInstanceOf(LdapConnectorException.class)
                .satisfies(e -> assertThat(String.valueOf(e.getMessage())).doesNotContain("s3cret-new"));
    }

    // ---- secrets: a password that never becomes a variable ----

    private static final String SECRET = "Tr0ub4dor&3-never-stored";

    private static Map<String, Object> withTransient(Map<String, Object> variables, String name, String secret) {
        return Variables.fromMap(variables).putValueTyped(name, Variables.stringValue(secret, true));
    }

    /** Every runtime variable, historic variable and variable update of the instance, rendered as text. */
    private String allVariableValues(ProcessInstance instance) {
        StringBuilder all = new StringBuilder();
        engine.getRuntimeService()
                .createVariableInstanceQuery()
                .processInstanceIdIn(instance.getId())
                .list()
                .forEach(v ->
                        all.append(v.getName()).append('=').append(v.getValue()).append('\n'));
        engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .list()
                .forEach(v ->
                        all.append(v.getName()).append('=').append(v.getValue()).append('\n'));
        engine.getHistoryService()
                .createHistoricDetailQuery()
                .processInstanceId(instance.getId())
                .variableUpdates()
                .list()
                .forEach(d -> {
                    HistoricVariableUpdate update = (HistoricVariableUpdate) d;
                    all.append(update.getVariableName())
                            .append('=')
                            .append(update.getValue())
                            .append('\n');
                });
        return all.toString();
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void authenticateReadsTheSecretFromATransientVariableAndLeavesNoTraceInHistory() {
        ProcessInstance instance = start(
                "authenticate-secret", withTransient(Map.of("dn", ALICE, "secretName", "pw"), "pw", "alice-secret"));

        assertThat(variable(instance, "authenticated")).isEqualTo(true);
        assertThat(allVariableValues(instance)).doesNotContain("alice-secret").contains("authenticated=true");
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void addAndReplaceTakeSecretAttributesFromTransientVariablesWithoutTrace() throws LDAPException {
        String dn = "uid=frank,ou=people,dc=example,dc=org";

        ProcessInstance added =
                start("add-secret", withTransient(Map.of("dn", dn, "uid", "frank", "secretName", "pw"), "pw", SECRET));
        assertThat(stored(dn).getAttributeValue("userPassword")).isEqualTo(SECRET);
        assertThat(allVariableValues(added)).doesNotContain(SECRET);

        ProcessInstance replaced =
                start("replace-secret", withTransient(Map.of("dn", dn, "secretName", "pw"), "pw", SECRET + "-2"));
        assertThat(variable(replaced, "modified")).isEqualTo(true);
        assertThat(stored(dn).getAttributeValue("userPassword")).isEqualTo(SECRET + "-2");
        assertThat(allVariableValues(replaced)).doesNotContain(SECRET);
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void aSecretVariableThatIsNotTransientIsRefused() {
        Map<String, Object> persistent = Map.of("dn", ALICE, "secretName", "pw", "pw", "alice-secret");

        assertThatThrownBy(() -> start("authenticate-secret", persistent))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("'pw' is not transient")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("alice-secret"));
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void aMissingSecretVariableFailsLoudly() {
        assertThatThrownBy(() -> start("authenticate-secret", Map.of("dn", ALICE, "secretName", "absent")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("'absent' does not exist");
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void passwordAndPasswordVariableTogetherAreRejected() {
        assertThatThrownBy(() -> start("authenticate-both", withTransient(Map.of("dn", ALICE), "pw", "alice-secret")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("either 'password' or 'passwordVariable'");
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void connectorInputsAreNotVariablesSoAPlainPasswordInputFromATransientSourceLeavesNoTraceEither() {
        // verified behaviour: the input parameters of a connector live in the connector's own scope, not in the
        // execution, so they are not written to history; only a persistent SOURCE variable would be
        ProcessInstance instance =
                start("authenticate-dn", withTransient(Map.of("dn", ALICE), "password", "alice-secret"));

        assertThat(variable(instance, "authenticated")).isEqualTo(true);
        assertThat(allVariableValues(instance)).doesNotContain("alice-secret");
    }

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void aPersistentSourceVariableIsOfCourseStored() {
        ProcessInstance instance = start("authenticate-dn", Map.of("dn", ALICE, "password", "alice-secret"));

        assertThat(allVariableValues(instance)).contains("password=alice-secret");
    }
}
