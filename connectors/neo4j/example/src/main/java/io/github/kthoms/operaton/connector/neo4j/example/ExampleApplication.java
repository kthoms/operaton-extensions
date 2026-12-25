/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.neo4j.example;

import io.github.kthoms.operaton.connector.neo4j.Neo4jDriverRegistry;
import io.github.kthoms.operaton.connector.neo4j.Neo4jOperation;
import io.github.kthoms.operaton.connector.neo4j.Neo4jOperations;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ExampleApplication {

    /**
     * The graph the fraud check queries: C-666 is flagged and shares the device D-1 with C-2; C-1 shares nothing; C-3
     * has four earlier payments. Every statement is a MERGE, so seeding again changes nothing.
     */
    static final List<String> SEED = List.of(
            "MERGE (f:Customer {id: 'C-666'}) SET f.flagged = true",
            "MERGE (c:Customer {id: 'C-1'}) SET c.flagged = false",
            "MERGE (c:Customer {id: 'C-2'}) SET c.flagged = false",
            "MERGE (c:Customer {id: 'C-3'}) SET c.flagged = false",
            "MATCH (f:Customer {id: 'C-666'}), (c:Customer {id: 'C-2'}) MERGE (d:Device {id: 'D-1'})"
                    + " MERGE (f)-[:USES]->(d) MERGE (c)-[:USES]->(d)",
            "MATCH (c:Customer {id: 'C-1'}) MERGE (d:Device {id: 'D-2'}) MERGE (c)-[:USES]->(d)",
            "MATCH (c:Customer {id: 'C-3'}) UNWIND range(1, 4) AS i MERGE (p:Payment {id: 'P-HISTORY-' + i})"
                    + " SET p.status = 'APPROVED' MERGE (c)-[:MADE]->(p)");

    public static void main(String[] args) {
        SpringApplication.run(ExampleApplication.class, args);
    }

    /** Seed users for the walkthrough (password equals the user id); {@code demo/demo} is the admin user. */
    @Bean
    ApplicationRunner seedUsers(IdentityService identityService) {
        return args -> {
            for (String id : new String[] {"alice", "bob"}) {
                if (identityService.createUserQuery().userId(id).count() == 0) {
                    User user = identityService.newUser(id);
                    user.setFirstName(id.substring(0, 1).toUpperCase() + id.substring(1));
                    user.setPassword(id);
                    identityService.saveUser(user);
                }
            }
        };
    }

    /** Seeds the graph through the connector's own operations and connections. */
    @Bean
    ApplicationRunner seedGraph(Neo4jDriverRegistry registry) {
        return args -> {
            Neo4jOperations operations = new Neo4jOperations(registry);
            for (String statement : SEED) {
                operations.execute(Neo4jOperation.WRITE, Map.of("query", statement), Map.of());
            }
        };
    }
}
