/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.unboundid.ldap.sdk.LDAPException;
import com.unboundid.ldap.sdk.Modification;
import com.unboundid.ldap.sdk.ModificationType;
import io.github.kthoms.operaton.connector.ldap.LdapOperations.Operation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.delegate.BpmnError;

/** Input handling and result shaping of the operations, without an engine. */
class LdapOperationsTest {

    static final String ALICE = "uid=alice,ou=people,dc=example,dc=org";
    static InMemoryDirectory directory = new InMemoryDirectory();
    static LdapConnectionRegistry registry = new LdapConnectionRegistry(Map.of("default", directory.properties()));
    static LdapOperations operations = new LdapOperations(registry);

    @AfterAll
    static void tearDown() {
        registry.close();
        directory.close();
    }

    @BeforeEach
    void restoreSeed() {
        directory.reset();
    }

    private static Map<String, Object> inputs(Object... keyValues) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @Test
    void searchWithoutFilterFails() {
        assertThatThrownBy(() -> operations.execute(Operation.SEARCH, inputs()))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("Input 'filter' is required");
    }

    @Test
    void unknownScopeAndResultFormatFail() {
        assertThatThrownBy(() -> operations.execute(Operation.SEARCH, inputs("filter", "(uid=*)", "scope", "deep")))
                .hasMessageContaining("Unknown scope 'deep'");
        assertThatThrownBy(
                        () -> operations.execute(Operation.SEARCH, inputs("filter", "(uid=*)", "resultFormat", "XML")))
                .hasMessageContaining("Unknown resultFormat 'XML'");
    }

    @Test
    void singleEntryFormatFailsWhenSeveralEntriesMatch() {
        assertThatThrownBy(() -> operations.execute(
                        Operation.SEARCH,
                        inputs("filter", "(objectClass=inetOrgPerson)", "resultFormat", "SINGLE_ENTRY")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("expected at most one");
    }

    @Test
    void searchWithAMissingBaseFails() {
        assertThatThrownBy(() -> operations.execute(
                        Operation.SEARCH, inputs("filter", "(uid=*)", "base", "ou=nothing,dc=example,dc=org")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("does not exist");
    }

    @Test
    void allowEmptyFalseFailsOnNoMatch() {
        assertThatThrownBy(() ->
                        operations.execute(Operation.SEARCH, inputs("filter", "(uid=nobody)", "allowEmpty", false)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("matched no entries");
    }

    @Test
    void emptyResultErrorCodeThrowsABpmnError() {
        assertThatThrownBy(() -> operations.execute(
                        Operation.SEARCH, inputs("filter", "(uid=nobody)", "emptyResultErrorCode", "NONE")))
                .isInstanceOf(BpmnError.class)
                .extracting(e -> ((BpmnError) e).getErrorCode())
                .isEqualTo("NONE");
    }

    @Test
    void valuesAreEscapedUnlessEscapingIsSwitchedOff() {
        // escaped (default): the wildcard is literal text and matches nothing
        assertThat(operations.execute(Operation.SEARCH, inputs("filter", "(uid={uid})", "uid", "a*")))
                .containsEntry("entryCount", 0);
        // escaping off: the same value acts as a wildcard (documented as unsafe for untrusted input)
        assertThat(operations.execute(
                        Operation.SEARCH, inputs("filter", "(uid={uid})", "uid", "a*", "escapeFilterValues", false)))
                .containsEntry("entryCount", 1);
    }

    @Test
    void parametersMapAndNamedInputsAreBothUsed() {
        Map<String, Object> out = operations.execute(
                Operation.SEARCH,
                inputs("filter", "(&(uid={uid})(sn={sn}))", "uid", "alice", "parameters", Map.of("sn", "Anderson")));

        assertThat(out).containsEntry("entryCount", 1);
    }

    @Test
    void valuesWithSpecialCharactersAreMatchedLiterally() {
        Map<String, Object> out = operations.execute(
                Operation.SEARCH, inputs("filter", "(description={d})", "d", "Team lead (QA) *star*"));

        assertThat(out).containsEntry("entryCount", 1);
    }

    @Test
    void searchReturnsListsAndFlattensSingleValuesOnRequest() {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> asLists = (List<Map<String, Object>>) operations
                .execute(Operation.SEARCH, inputs("filter", "(uid=bob)"))
                .get("result");
        assertThat(asLists.get(0))
                .containsEntry("uid", List.of("bob"))
                .containsEntry("dn", "uid=bob,ou=people,dc=example,dc=org");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> flat = (List<Map<String, Object>>) operations
                .execute(Operation.SEARCH, inputs("filter", "(uid=bob)", "singleValues", true))
                .get("result");
        assertThat(flat.get(0)).containsEntry("uid", "bob");
    }

    @Test
    void binaryValuesAreReturnedBase64Encoded() throws LDAPException {
        directory.server().modify(ALICE, new Modification(ModificationType.REPLACE, "jpegPhoto", new byte[] {
            (byte) 0xFF, (byte) 0xD8, 0x00
        }));

        @SuppressWarnings("unchecked")
        Map<String, Object> entry = (Map<String, Object>) operations
                .execute(Operation.READ, inputs("dn", ALICE, "attributes", "jpegPhoto"))
                .get("result");

        assertThat(entry.get("jpegPhoto")).isEqualTo(List.of("/9gA"));
    }

    @Test
    void anInvalidDnIsRejectedBeforeTheDirectoryIsAsked() {
        assertThatThrownBy(() -> operations.execute(Operation.READ, inputs("dn", "not a dn")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("not a valid distinguished name");
    }

    @Test
    void addWithoutAttributesFails() {
        assertThatThrownBy(() -> operations.execute(Operation.ADD, inputs("dn", "uid=x,ou=people,dc=example,dc=org")))
                .hasMessageContaining("at least one attribute");
    }

    @Test
    void addOfAnExistingEntryFailsWithTheResultCode() {
        assertThatThrownBy(() -> operations.execute(
                        Operation.ADD,
                        inputs(
                                "dn",
                                ALICE,
                                "attributes",
                                Map.of(
                                        "objectClass",
                                        List.of("top", "inetOrgPerson"),
                                        "uid",
                                        "alice",
                                        "cn",
                                        "x",
                                        "sn",
                                        "x"))))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("entry already exists (68)")
                .extracting(e -> ((LdapConnectorException) e).getResultCode())
                .isEqualTo(68);
    }

    @Test
    void addViolatingTheSchemaFailsLoudly() {
        assertThatThrownBy(() -> operations.execute(
                        Operation.ADD,
                        inputs(
                                "dn",
                                "uid=bad,ou=people,dc=example,dc=org",
                                "attributes",
                                Map.of("objectClass", "inetOrgPerson", "uid", "bad"))))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("object class violation (65)");
    }

    @Test
    void modifyWithoutChangesFails() {
        assertThatThrownBy(() -> operations.execute(Operation.MODIFY, inputs("dn", ALICE)))
                .hasMessageContaining("needs at least one change");
    }

    @Test
    void modifyRejectsUnknownOperationsAndEmptyAdds() {
        assertThatThrownBy(() -> operations.execute(
                        Operation.MODIFY,
                        inputs(
                                "dn",
                                ALICE,
                                "modifications",
                                List.of(Map.of("operation", "swap", "attribute", "cn", "values", "x")))))
                .hasMessageContaining("Unknown modification operation 'swap'");
        assertThatThrownBy(() ->
                        operations.execute(Operation.MODIFY, inputs("dn", ALICE, "add", Map.of("mail", List.of()))))
                .hasMessageContaining("needs at least one value");
    }

    @Test
    void removeAcceptsAMapToRemoveSpecificValues() throws LDAPException {
        operations.execute(Operation.MODIFY, inputs("dn", ALICE, "remove", Map.of("mail", "alice@example.org")));

        assertThat(directory.server().getEntry(ALICE).getAttributeValues("mail"))
                .containsExactly("a.anderson@example.org");
    }

    @Test
    void authenticateRejectsAmbiguousFilters() {
        assertThatThrownBy(() -> operations.execute(
                        Operation.AUTHENTICATE, inputs("filter", "(objectClass=inetOrgPerson)", "password", "x")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("more than one entry");
    }

    @Test
    void authenticateNeedsDnOrFilter() {
        assertThatThrownBy(() -> operations.execute(Operation.AUTHENTICATE, inputs("password", "x")))
                .hasMessageContaining("needs 'dn' or 'filter'");
    }

    @Test
    void authenticateDoesNotChangeTheIdentityOfThePool() {
        operations.execute(Operation.AUTHENTICATE, inputs("dn", ALICE, "password", "alice-secret"));

        // the pooled connection is bound as the service account again: it can still read the whole directory
        assertThat(operations.execute(Operation.SEARCH, inputs("filter", "(objectClass=groupOfNames)")))
                .containsEntry("entryCount", 1);
    }

    @Test
    void aWrongTypeOfInputNamesTheInput() {
        assertThatThrownBy(() -> operations.execute(Operation.SEARCH, inputs("filter", "(uid=*)", "sizeLimit", "many")))
                .hasMessageContaining("Input 'sizeLimit' must be an integer");
        assertThatThrownBy(() -> operations.execute(Operation.SEARCH, inputs("filter", "(uid=*)", "truncate", "maybe")))
                .hasMessageContaining("Input 'truncate' must be true or false");
        assertThatThrownBy(() -> operations.execute(Operation.ADD, inputs("dn", ALICE, "attributes", "cn=x")))
                .hasMessageContaining("Input 'attributes' must be a map");
    }

    @Test
    void modificationsHelperKeepsTheOrderListThenShorthands() {
        List<Modification> list = LdapOperations.modifications(new LdapParameters(inputs(
                "modifications", List.of(Map.of("operation", "add", "attribute", "mail", "values", "a@b")),
                "replace", Map.of("cn", "New"),
                "remove", List.of("description"))));

        assertThat(list)
                .extracting(Modification::getModificationType)
                .containsExactly(ModificationType.ADD, ModificationType.REPLACE, ModificationType.DELETE);
    }

    @Test
    void aMalformedModificationNeverEchoesItsValues() {
        List<Map<String, Object>> modifications =
                List.of(Map.of("attribute", "userPassword", "values", List.of("s3cret-new")));

        assertThatThrownBy(
                        () -> operations.execute(Operation.MODIFY, inputs("dn", ALICE, "modifications", modifications)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("Element 0 of 'modifications'")
                .hasMessageContaining("attribute")
                .satisfies(e -> assertThat(e.getMessage() + e.getCause()).doesNotContain("s3cret-new"));
    }

    @Test
    void replaceWithANullValueFailsInsteadOfDeletingTheAttribute() throws LDAPException {
        Map<String, Object> replace = new HashMap<>();
        replace.put("mail", null);

        assertThatThrownBy(() -> operations.execute(Operation.MODIFY, inputs("dn", ALICE, "replace", replace)))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("null value")
                .hasMessageContaining("explicit empty list");
        assertThat(directory.server().getEntry(ALICE).getAttributeValues("mail"))
                .hasSize(2);
    }

    @Test
    void aModificationsElementWithoutValuesFailsForReplaceAndAddButRemovesForRemove() throws LDAPException {
        for (String operation : List.of("replace", "add")) {
            assertThatThrownBy(() -> operations.execute(
                            Operation.MODIFY,
                            inputs(
                                    "dn",
                                    ALICE,
                                    "modifications",
                                    List.of(Map.of("operation", operation, "attribute", "mail")))))
                    .isInstanceOf(LdapConnectorException.class)
                    .hasMessageContaining("has no 'values'");
        }
        assertThat(directory.server().getEntry(ALICE).getAttributeValues("mail"))
                .hasSize(2);

        operations.execute(
                Operation.MODIFY,
                inputs("dn", ALICE, "modifications", List.of(Map.of("operation", "remove", "attribute", "mail"))));
        assertThat(directory.server().getEntry(ALICE).hasAttribute("mail")).isFalse();
    }

    @Test
    void anExplicitEmptyListRemovesTheValuesWithReplace() throws LDAPException {
        operations.execute(Operation.MODIFY, inputs("dn", ALICE, "replace", Map.of("mail", List.of())));

        assertThat(directory.server().getEntry(ALICE).hasAttribute("mail")).isFalse();
    }

    @Test
    void removeWithANullValueFails() {
        Map<String, Object> remove = new HashMap<>();
        remove.put("mail", null);

        assertThatThrownBy(() -> operations.execute(Operation.MODIFY, inputs("dn", ALICE, "remove", remove)))
                .hasMessageContaining("null value");
    }

    @Test
    void credentialAttributesAreLeftOutUnlessRequested() {
        @SuppressWarnings("unchecked")
        Map<String, Object> searched = ((List<Map<String, Object>>) operations
                        .execute(Operation.SEARCH, inputs("filter", "(uid=alice)"))
                        .get("result"))
                .get(0);
        assertThat(searched).containsKey("cn").doesNotContainKey("userPassword");

        @SuppressWarnings("unchecked")
        Map<String, Object> read = (Map<String, Object>)
                operations.execute(Operation.READ, inputs("dn", ALICE)).get("result");
        assertThat(read).containsKey("cn").doesNotContainKey("userPassword");

        @SuppressWarnings("unchecked")
        Map<String, Object> requested = (Map<String, Object>) operations
                .execute(Operation.READ, inputs("dn", ALICE, "attributes", "uid,userPassword"))
                .get("result");
        assertThat(requested).containsKey("userPassword");

        @SuppressWarnings("unchecked")
        Map<String, Object> searchedRequested = ((List<Map<String, Object>>) operations
                        .execute(Operation.SEARCH, inputs("filter", "(uid=alice)", "attributes", "USERPASSWORD"))
                        .get("result"))
                .get(0);
        assertThat(searchedRequested).containsKey("userPassword");
    }

    @Test
    void searchReportsTheNumberOfSearchResultReferences() {
        assertThat(operations.execute(Operation.SEARCH, inputs("filter", "(uid=alice)")))
                .containsEntry("referenceCount", 0);
    }

    @Test
    void aClosedRegistryFailsLoudly() {
        LdapConnectionRegistry closed = new LdapConnectionRegistry(Map.of("default", directory.properties()));
        closed.close();

        assertThatThrownBy(() -> new LdapOperations(closed).execute(Operation.SEARCH, inputs("filter", "(uid=*)")))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("registry is closed");
    }

    @Test
    void emptyModificationInputsFailBeforeAnythingIsSent() throws LDAPException {
        for (String input : List.of("replaceSecrets", "add", "replace", "remove", "modifications")) {
            Object empty = input.equals("remove") || input.equals("modifications") ? List.of() : Map.of();
            assertThatThrownBy(() -> new LdapOperations(registry, name -> "x")
                            .execute(Operation.MODIFY, inputs("dn", ALICE, input, empty)))
                    .as(input)
                    .isInstanceOf(LdapConnectorException.class)
                    .hasMessageContaining("needs at least one change");
        }
        assertThat(directory.server().getEntry(ALICE)).isNotNull();
        // the pool is unharmed
        assertThat(operations.execute(Operation.SEARCH, inputs("filter", "(uid=alice)")))
                .containsEntry("entryCount", 1);
    }
}
