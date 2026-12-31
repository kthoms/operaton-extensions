/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.barcode.connector.BarcodeConnector;
import io.github.kthoms.operaton.connector.barcode.connector.BarcodeResponse;
import io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeType;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.operaton.connect.ConnectorRequestException;

/**
 * Which service a connector runs a call on: the default one only while no configured service was ever set, never
 * closed under a running call, and no fallback to the default limits once the configured one is gone.
 */
class ConnectorServiceLifecycleTest {

    private static final BarcodeService.Settings DEFAULTS = BarcodeService.Settings.defaults();

    private static BarcodeService.Settings strict() {
        return new BarcodeService.Settings(
                DEFAULTS.defaultImageFormat(),
                DEFAULTS.defaultWidth(),
                DEFAULTS.defaultHeight(),
                DEFAULTS.maxImageWidth(),
                DEFAULTS.maxImageHeight(),
                64,
                DEFAULTS.maxImagePixels(),
                DEFAULTS.operationTimeoutMillis(),
                1);
    }

    private static BarcodeResponse decode(BarcodeConnector connector, byte[] image) {
        return connector.execute(connector.createRequest().with("image", image));
    }

    @Test
    void theDefaultServiceIsUsedUntilAConfiguredOneIsSet() {
        BarcodeConnector connector = new BarcodeConnector(BarcodeAction.Operation.DECODE);
        byte[] blank = TestImages.blank(50, 50, "png");

        assertThat((Object) decode(connector, blank).getResponseParameter("found"))
                .isEqualTo(false);

        try (BarcodeService configured = new BarcodeService(strict())) {
            connector.setService(configured, 2000);
            // the configured limit of 64 bytes applies now: the PNG is bigger
            assertThatThrownBy(() -> decode(connector, blank))
                    .isInstanceOf(ConnectorRequestException.class)
                    .hasMessageContaining("larger than the limit of 64 bytes");
        }
    }

    @Test
    void theDefaultServiceIsNotClosedWhileACallRunsOnItWhenAConfiguredOneIsSet() {
        BarcodeConnector connector = new BarcodeConnector(BarcodeAction.Operation.DECODE);
        byte[] png = TestImages.blank(50, 50, "png");
        AtomicReference<Object> found = new AtomicReference<>();
        // the interceptor runs inside the call: the configured service is set while the call holds the default one
        connector.addRequestInterceptor(invocation -> {
            try (BarcodeService configured = new BarcodeService(strict())) {
                connector.setService(configured, 2000);
            }
            return invocation.proceed();
        });

        found.set(decode(connector, png).getResponseParameter("found"));

        assertThat(found.get()).isEqualTo(false);
    }

    @Test
    void afterTheConfiguredServiceWasTakenBackEveryCallFailsInsteadOfUsingDefaultLimits() {
        BarcodeConnector connector = new BarcodeConnector(BarcodeAction.Operation.ENCODE);
        BarcodeService configured = new BarcodeService(strict());
        connector.setService(configured, 2000);
        configured.close();
        connector.clearService(configured);

        assertThatThrownBy(() -> connector.execute(connector
                        .createRequest()
                        .with("format", BarcodeType.QR_CODE.name())
                        .with("content", "4711")))
                .isInstanceOf(ConnectorRequestException.class)
                .hasMessageContaining("was closed: the connector does not fall back to the default limits");

        // a service that is set again serves calls again
        try (BarcodeService again = new BarcodeService(DEFAULTS)) {
            connector.setService(again, 2000);
            BarcodeResponse response = connector.execute(connector
                    .createRequest()
                    .with("format", BarcodeType.QR_CODE.name())
                    .with("content", "4711"));
            assertThat((Object) response.getResponseParameter("format")).isEqualTo("QR_CODE");
        }
    }

    @Test
    void clearingAnotherServiceLeavesTheConfiguredOneInPlace() {
        BarcodeConnector connector = new BarcodeConnector(BarcodeAction.Operation.ENCODE);
        try (BarcodeService configured = new BarcodeService(DEFAULTS);
                BarcodeService other = new BarcodeService(DEFAULTS)) {
            connector.setService(configured, 2000);
            connector.clearService(other);

            BarcodeResponse response = connector.execute(
                    connector.createRequest().with("format", "QR_CODE").with("content", "4711"));

            assertThat((Object) response.getResponseParameter("format")).isEqualTo("QR_CODE");
        }
    }
}
