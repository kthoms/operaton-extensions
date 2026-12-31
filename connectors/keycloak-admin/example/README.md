# Keycloak Admin connector — example

ACME's IT service keeps the Keycloak accounts of its employees in step with HR. When HR reports a new hire, a process creates the account, puts it into the department group, grants the roles and sends the welcome email. When someone leaves, a second process locks the account at once and deletes it after a retention period. The Keycloak Admin connector does every Keycloak step.

## What it shows

- `keycloak-admin-user-find`, `-user-create`, `-user-groups-add`, `-user-realm-roles-add`, `-user-client-roles-add`, `-user-execute-actions-email`, `-user-disable`, `-user-logout`, `-user-client-roles-remove` and `-user-delete` as connectors in two BPMN processes
- a user name that is taken, caught as the BPMN error `KEYCLOAK_CONFLICT` (`bpmnErrorOn: CONFLICT`) by an error boundary event and handed to a person who chooses another one
- `asyncBefore` on every service task, so each Keycloak call is its own transaction and a failed job retries only that step
- one connection in `application.yaml` whose service account has only the `realm-management` roles the processes need, with `allowed-group-paths` and `allowed-roles` that bound what a process can grant, and a client secret read from the environment
- a group name built from process data (`/departments/${department}`) that cannot reach any group outside the configured list

## Process model

![Employee onboarding](src/main/resources/bpmn/employee-onboarding.png)

**Employee onboarding** (`employee-onboarding`, `src/main/resources/bpmn/employee-onboarding.bpmn`):

1. Looks up the employee's email with `keycloak-admin-user-find`. If an account exists, the process ends at *Already provisioned*.
2. Otherwise creates the user with `keycloak-admin-user-create`, storing the department and the employee number as attributes. A user name that is taken comes back as the BPMN error `KEYCLOAK_CONFLICT`. It leads to the user task *Choose another username* for the `demo` user, and then back to *Create user*.
3. Adds the user to `/departments/<department>`.
4. Grants the realm role `employee` and the `intranet` client's role `reader`.
5. Sends the email that asks the employee to verify the address and set a password. The link is valid for three days and leads back to the intranet.

![Employee offboarding](src/main/resources/bpmn/employee-offboarding.png)

**Employee offboarding** (`employee-offboarding`, `src/main/resources/bpmn/employee-offboarding.bpmn`):

1. Disables the account.
2. Ends every session.
3. Revokes the intranet role.
4. Waits for the retention period (`retention`, an ISO-8601 duration such as `P30D`).
5. Deletes the account.

## Prerequisites

JDK 21, Docker.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/keycloak-admin
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL, Keycloak (realm "acme") and Mailpit
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
# the throw-away demo secret of keycloak/acme-realm.json; the application has no default and does not start without it
KEYCLOAK_CLIENT_SECRET=example-provisioning-secret ./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
# Keycloak admin console: http://localhost:8180 (admin / admin), realm "acme"
# Mailpit (the welcome emails): http://localhost:8025
```

Keycloak runs in development mode and keeps the realm in memory: every restart begins with the imported `keycloak/acme-realm.json`. A real installation keeps the secret in its secret store.

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`), because Cockpit uses the demo user and the REST API is unauthenticated. All ports of `compose.yaml` are bound to `127.0.0.1` too.

## Walkthrough

1. Start an onboarding from Cockpit, or through the REST API:

   ```bash
   curl -s -X POST http://localhost:8080/engine-rest/process-definition/key/employee-onboarding/start \
     -H 'Content-Type: application/json' \
     -d '{"variables": {
           "username": {"value": "ghopper"}, "email": {"value": "grace@acme.example"},
           "firstName": {"value": "Grace"}, "lastName": {"value": "Hopper"},
           "department": {"value": "engineering"}, "employeeNumber": {"value": "E-1906"}}}'
   ```

   The user appears in the Keycloak admin console with the attributes `department` and `employeeNumber`, in the group `/departments/engineering`, with the roles; the welcome email is in Mailpit.
2. Taken user name: start it a second time with another email and the same `username`. The process waits in the task *Choose another username* in Tasklist; complete it with a new `username`.
3. Existing account: start it with an email that already has an account; the process ends at *Already provisioned* and creates nothing.
4. Offboarding: start `employee-offboarding` with `username` and `retention` (`PT1M`). The account is disabled and signed out at once and deleted a minute later.
5. A department that is not in the list: start an onboarding with the `department` `engineering,/departments/finance`. The text is one group name, never two, and it is not in `allowed-group-paths`: the job fails before any request to the group endpoints and Cockpit shows an incident naming `allowed-group-paths`. The user stays in no group.

## How it works

- `src/main/resources/bpmn/employee-onboarding.bpmn` and `employee-offboarding.bpmn`: the `keycloak-admin-*` connectors, their input and output parameters, `bpmnErrorOn` and the error boundary event.
- `src/main/resources/application.yaml`: the connection `acme` under `operaton.extensions.connector.keycloak-admin.connections`, with the secret from `KEYCLOAK_CLIENT_SECRET` and the lists `allowed-group-paths` and `allowed-roles`. Without them the connection refuses every group and role change (an empty list denies; `*` as the only entry allows all). `allowed-roles` names the realm role as `employee` and the intranet's client role as `intranet/reader`, which matches the role `reader` of that client only. A model that builds a group or role name from process data needs such a list: the connector never splits a name at commas and refuses `.` and `..`, and the list bounds the rest.
- `keycloak/acme-realm.json`: the client `operaton-provisioning`, whose service account has only the `realm-management` roles the processes need; the realm's SMTP server; and the user profile that declares the attributes `department` and `employeeNumber` (visible and editable by administrators only). Keycloak 24 and newer drop attributes that the user profile does not declare. The client secret in it is a throw-away demo value.
- `compose.yaml`: PostgreSQL, Keycloak with the realm and Mailpit, all on loopback ports.

## Run the tests

```bash
./mvnw verify                 # from connectors/keycloak-admin: the extension's tests and the example's Testcontainers integration tests, Docker required
```

`EmployeeAccountsIT` starts PostgreSQL, Keycloak with the shipped `keycloak/acme-realm.json`, and Mailpit. It then runs four cases and checks each in Keycloak as its administrator:

- an onboarding followed by an offboarding: attributes, group, roles, the welcome email in Mailpit, and the deleted account
- a taken user name, which is chosen again through the user task
- an employee who already has an account, which is not provisioned twice
- a department that holds a comma and a second group path, which ends in an incident and no group membership
