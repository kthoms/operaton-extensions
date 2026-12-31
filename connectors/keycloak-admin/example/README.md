# Keycloak Admin — example

ACME's IT service keeps the Keycloak accounts of its employees in step with HR. When HR reports a new hire, a process creates the account, puts it into the department group, grants the roles and sends the welcome email. When someone leaves, a second process locks the account at once and deletes it after a retention period. The Keycloak Admin connector does every Keycloak step.

## Process model

![Employee onboarding](src/main/resources/bpmn/employee-onboarding.png)

**Employee onboarding** (`employee-onboarding`):

1. Looks up the employee's email with `keycloak-admin-user-find`. If an account exists, the process ends at *Already provisioned*.
2. Otherwise creates the user with `keycloak-admin-user-create`, storing the department and the employee number as attributes. A user name that is taken comes back as the BPMN error `KEYCLOAK_CONFLICT` (`bpmnErrorOn: CONFLICT`). It leads to the user task *Choose another username* for the `demo` user, and then back to *Create user*.
3. Adds the user to `/departments/<department>`.
4. Grants the realm role `employee` and the `intranet` client's role `reader`.
5. Sends the email that asks the employee to verify the address and set a password. The link is valid for three days and leads back to the intranet.

![Employee offboarding](src/main/resources/bpmn/employee-offboarding.png)

**Employee offboarding** (`employee-offboarding`):

1. Disables the account.
2. Ends every session.
3. Revokes the intranet role.
4. Waits for the retention period (`retention`, an ISO-8601 duration such as `P30D`).
5. Deletes the account.

Every service task is `asyncBefore`, so each Keycloak call is its own transaction and a failure retries only that step.

## Run it

From the extension's root, which has its own Maven Wrapper:

```bash
cd connectors/keycloak-admin
docker compose -f example/compose.yaml up -d --wait   # PostgreSQL, Keycloak (realm "acme") and Mailpit
./mvnw install -Dmaven.test.skip                      # the extension's artifacts the example uses
./mvnw -pl example spring-boot:run
# Cockpit / Tasklist: http://localhost:8080 (demo / demo)
# Keycloak admin console: http://localhost:8180 (admin / admin), realm "acme"
# Mailpit (the welcome emails): http://localhost:8025
```

Start an onboarding from Cockpit, or through the REST API:

```bash
curl -s -X POST http://localhost:8080/engine-rest/process-definition/key/employee-onboarding/start \
  -H 'Content-Type: application/json' \
  -d '{"variables": {
        "username": {"value": "ghopper"}, "email": {"value": "grace@acme.example"},
        "firstName": {"value": "Grace"}, "lastName": {"value": "Hopper"},
        "department": {"value": "engineering"}, "employeeNumber": {"value": "E-1906"}}}'
```

Start it a second time with another email and the same `username` to see the *Choose another username* task in Tasklist. Start `employee-offboarding` with `username` and `retention` (`PT1M`) to remove the account again.

Keycloak runs in development mode and keeps the realm in memory: every restart begins with the imported `keycloak/acme-realm.json`. The realm's client secret (`example-provisioning-secret`) is a throw-away demo value, used by `application.yaml` unless `KEYCLOAK_CLIENT_SECRET` is set. A real installation keeps the secret in its secret store.

The example listens on `127.0.0.1` only (`server.address: ${SERVER_ADDRESS:127.0.0.1}` in `application.yaml`), because Cockpit uses the demo user and the REST API is unauthenticated. All ports of `compose.yaml` are bound to `127.0.0.1` too.

## Test it

```bash
./mvnw verify                 # from connectors/keycloak-admin: the extension's tests and the example's Testcontainers integration tests, Docker required
```

`EmployeeAccountsIT` starts PostgreSQL, Keycloak with the shipped `keycloak/acme-realm.json`, and Mailpit. It then runs three cases and checks each in Keycloak as its administrator:

- an onboarding followed by an offboarding: attributes, group, roles, the welcome email in Mailpit, and the deleted account
- a taken user name, which is chosen again through the user task
- an employee who already has an account, which is not provisioned twice

## What to look at

- `src/main/resources/bpmn/employee-onboarding.bpmn` and `employee-offboarding.bpmn`: the `keycloak-admin-*` connectors, their input and output parameters, `bpmnErrorOn` and the error boundary event.
- `src/main/resources/application.yaml`: the connection `acme` under `operaton.extensions.connector.keycloak-admin.connections`.
- `keycloak/acme-realm.json`: the client `operaton-provisioning`, whose service account has only the `realm-management` roles the processes need; the realm's SMTP server; and the user profile that declares the attributes `department` and `employeeNumber` (visible and editable by administrators only). Keycloak 24 and newer drop attributes that the user profile does not declare.
