/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.example;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** Prepares a fresh Mattermost server over its REST API: admin, team, channel and an access token. */
final class MattermostSetup {

    static final String ADMIN_PASSWORD = "Admin-pass-1234!";

    final String baseUrl;
    final String token;
    final String channelId;
    private final RestClient client;

    private MattermostSetup(String baseUrl, String token, String channelId, RestClient client) {
        this.baseUrl = baseUrl;
        this.token = token;
        this.channelId = channelId;
        this.client = client;
    }

    @SuppressWarnings("unchecked")
    static MattermostSetup prepare(String baseUrl) {
        RestClient anonymous = RestClient.builder().baseUrl(baseUrl + "/api/v4").build();
        anonymous
                .post()
                .uri("/users")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("email", "admin@example.com", "username", "admin", "password", ADMIN_PASSWORD))
                .retrieve()
                .toBodilessEntity();
        String session = anonymous
                .post()
                .uri("/users/login")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("login_id", "admin", "password", ADMIN_PASSWORD))
                .retrieve()
                .toBodilessEntity()
                .getHeaders()
                .getFirst("Token");
        RestClient admin = RestClient.builder()
                .baseUrl(baseUrl + "/api/v4")
                .defaultHeader("Authorization", "Bearer " + session)
                .build();
        Map<String, Object> team = admin.post()
                .uri("/teams")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("name", "demo", "display_name", "Demo", "type", "O"))
                .retrieve()
                .body(Map.class);
        Map<String, Object> channel = admin.post()
                .uri("/channels")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("team_id", team.get("id"), "name", "approvals", "display_name", "Approvals", "type", "O"))
                .retrieve()
                .body(Map.class);
        Map<String, Object> me = admin.get().uri("/users/me").retrieve().body(Map.class);
        Map<String, Object> token = admin.post()
                .uri("/users/{id}/tokens", me.get("id"))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("description", "chat connector IT"))
                .retrieve()
                .body(Map.class);
        RestClient authorised = RestClient.builder()
                .baseUrl(baseUrl + "/api/v4")
                .defaultHeader("Authorization", "Bearer " + token.get("token"))
                .build();
        return new MattermostSetup(baseUrl, (String) token.get("token"), (String) channel.get("id"), authorised);
    }

    /** The posts of the channel, oldest first. */
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> posts() {
        Map<String, Object> page =
                client.get().uri("/channels/{id}/posts", channelId).retrieve().body(Map.class);
        List<String> order = (List<String>) page.get("order");
        Map<String, Map<String, Object>> byId = (Map<String, Map<String, Object>>) page.get("posts");
        List<String> oldestFirst = new ArrayList<>(order);
        Collections.reverse(oldestFirst);
        return oldestFirst.stream().map(byId::get).toList();
    }
}
