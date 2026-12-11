/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.spring;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * The auto-configuration validates the request size bound once at startup; a later change of the bound properties
 * bean (a property refresh, a setter call) must not lift or break that bound.
 */
class A2aServerControllerSnapshotTest {

    @Test
    void changingTheBoundPropertiesAfterConstructionDoesNotLiftTheRequestSizeBound() throws IOException {
        A2aConnectorProperties.Server config = new A2aConnectorProperties.Server();
        config.setMaxRequestBytes(10);
        // the 413 answer is given before the server is used, so no server is needed
        A2aServerController controller = new A2aServerController(null, config);

        config.setMaxRequestBytes(Integer.MAX_VALUE);
        config.setPath("/elsewhere");

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/a2a");
        request.setContent("x".repeat(11).getBytes());
        ResponseEntity<String> response = controller.rpc(request);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getBody()).contains("The request is larger than 10 bytes");
    }
}
