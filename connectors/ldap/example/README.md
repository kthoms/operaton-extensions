# LDAP connector - example

A new employee is hired: the process checks that the username is free in the company directory, creates the
account, adds it to the `staff` group and verifies that the initial password works, using `ldap-search`,
`ldap-add`, `ldap-modify` and `ldap-authenticate` against an OpenLDAP server.

## What it shows

- `ldap-search` with a filter template: the username is a `{uid}` placeholder, escaped by the connector
- `ldap-add` building an `inetOrgPerson` from process variables, with the DN built by `${directory.userDn(uid)}`
  (`LdapDns.child`), so a username containing `,` or `+` cannot move or rename the entry
- `ldap-modify` adding the new account to a group
- `ldap-authenticate` as a post-condition check of the initial password
- `alreadyExistsErrorCode` mapped to an error boundary event (two onboardings racing for one username)
- a second process, `employee-offboarding`: `ldap-read` (with `notFoundErrorCode`), `ldap-modify` (remove a group member)
  and `ldap-delete`
- the initial password as a **transient** variable that the connector reads itself (`secretAttributes` of `ldap-add`,
  `passwordVariable` of `ldap-authenticate`): its value is in no runtime variable, historic variable or variable
  update. `ExampleApplicationIT` scans all of them for the value.

## Process model

![Employee onboarding](src/main/resources/bpmn/employee-onboarding.png)

[`src/main/resources/bpmn/employee-onboarding.bpmn`](src/main/resources/bpmn/employee-onboarding.bpmn) (open it in
Cockpit or bpmn.io): Hire approved, Check username is free, gateway "Username free?" (otherwise Rejected: username
taken), Create directory account (an error boundary event also leads to Rejected: username taken), Add account to
staff group, Verify initial login, gateway "Login works?" (otherwise Failed: initial login rejected), Account ready.

`employee-offboarding` ("Employee leaves"): Read directory account (an error boundary event "No account" leads to
"Nothing to do: no account"), Remove account from staff group, Delete directory account, "Account removed".

![Employee offboarding](src/main/resources/bpmn/employee-offboarding.png)

## Prerequisites

JDK 21, Docker.

## Run it

```bash
cd connectors/ldap                                    # the extension's root, with its own Maven Wrapper
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL (engine) and OpenLDAP (seeded from ldif/)
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
```

Throwaway credentials: PostgreSQL `operaton` / `operaton` on port 5432; OpenLDAP `cn=admin,dc=example,dc=org` /
`admin-secret` on port 1389. The directory has the base `dc=example,dc=org`, the user `alice` and the group `staff`.

## Walkthrough

Start `employee-onboarding` from Java with the string variables `uid`, `givenName`, `surname` and `mail` and the
**transient** variable `initialPassword`, as `ExampleApplicationIT` does:

```java
runtimeService.startProcessInstanceByKey("employee-onboarding", Variables.createVariables()
        .putValue("uid", "bwilson").putValue("givenName", "Bea").putValue("surname", "Wilson")
        .putValue("mail", "bea.wilson@example.org")
        .putValueTyped("initialPassword", Variables.stringValue("welcome-1", true)));
```

Cockpit's start dialog cannot create transient variables, which is why the walkthrough does not use it: a password
entered there would be stored in the engine database and history. A transient variable lives only in the transaction
of the start call, so everything that needs it must run before the first wait state or asynchronous continuation (the
whole process here is synchronous). OpenLDAP stores `userPassword` as given unless a password-hashing overlay is
configured; a production directory hashes it.

- `uid=bwilson`: ends in "Account ready". Check the result with
  `docker compose -f example/compose.yaml exec openldap ldapsearch -x -H ldap://localhost:1389 -D cn=admin,dc=example,dc=org -w admin-secret -b dc=example,dc=org '(uid=bwilson)'`;
  `cn=staff,ou=groups,dc=example,dc=org` has the new `member`.
- `uid=alice`: ends in "Rejected: username taken"; the directory is unchanged.
- `employee-offboarding` with `uid=bwilson`: ends in "Account removed", the entry and its `member` value are gone;
  with an unknown uid it ends in "Nothing to do: no account".
- `uid=eve,ou=groups`: the account is created as `uid=eve\,ou=groups,ou=people,dc=example,dc=org`; nothing is
  created in `ou=groups`.

## How it works

- Connection: `src/main/resources/application.yaml` (`operaton.extensions.connector.ldap.connections.default`); the
  Spring Boot starter registers the connector, no Java code is needed for it.
- The DN rule: [`Directory`](src/main/java/io/github/kthoms/operaton/connector/ldap/example/Directory.java), used as
  `${directory.userDn(uid)}` in the "Create directory account" task.
- Seed data: [`ldif/`](ldif/), loaded by `compose.yaml` and by the integration test.

## Run the tests

```bash
./mvnw verify                 # from the extension's root: its tests and the example's integration tests; Testcontainers integration tests (PostgreSQL, OpenLDAP), Docker required
```
