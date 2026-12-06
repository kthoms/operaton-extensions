/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.azure.identity.ClientSecretCredential;
import com.azure.identity.DefaultAzureCredential;
import com.azure.identity.ManagedIdentityCredential;
import com.azure.storage.blob.models.UserDelegationKey;
import com.azure.storage.blob.sas.BlobContainerSasPermission;
import com.azure.storage.blob.sas.BlobServiceSasSignatureValues;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobResults.SasResult;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobStore.SasSigning;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The ways to authenticate: connection string, account key (covered by the other tests), SAS token
 * and Azure identity. Key, connection string and SAS token run against Azurite; the identity
 * credentials are constructed without any network access, and the user delegation SAS is signed
 * with a fixed key because Azurite serves user delegation keys only over HTTPS with OAuth.
 */
class AzureBlobAuthenticationTest {

    private static String container;

    @BeforeAll
    static void setUp() {
        AzuriteSupport.ensureStarted();
        container = AzuriteSupport.newContainer();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static AzureBlobStoreRegistry registry(AzureBlobStoreConfig config) {
        return new AzureBlobStoreRegistry(Map.of("s", config), "s");
    }

    @Test
    void connectionStringWithAccountKeyDoesEverythingIncludingSas() {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setConnectionString(AzuriteSupport.connectionString());
        config.setContainer(container);
        config.setMaxTries(1);
        config.setAllowInsecureHttp(true);
        try (AzureBlobStoreRegistry registry = registry(config)) {
            AzureBlobStore store = registry.store(null);
            assertThat(store.sasSigning()).isEqualTo(SasSigning.ACCOUNT_KEY);

            store.put(null, "cs/a.txt", bytes("via connection string"), "text/plain", null);
            assertThat(store.get(null, "cs/a.txt", null, null).content()).isEqualTo(bytes("via connection string"));
            SasResult sas = store.sas(null, "cs/a.txt", null, null, null, null);
            assertThat(sas.url()).contains("cs/a.txt?").contains("sig=");
            assertThat(sas.userDelegation()).isFalse();
        }
    }

    @Test
    void sasTokenAuthenticatesEveryOperationIncludingCopyAndMove() {
        BlobContainerSasPermission all = new BlobContainerSasPermission()
                .setReadPermission(true)
                .setCreatePermission(true)
                .setWritePermission(true)
                .setDeletePermission(true)
                .setListPermission(true);
        String token = AzuriteSupport.adminContainer(container)
                .generateSas(new BlobServiceSasSignatureValues(
                        OffsetDateTime.now(ZoneOffset.UTC).plusHours(1), all));
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setEndpoint(AzuriteSupport.endpoint());
        config.setSasToken("?" + token);
        config.setContainer(container);
        config.setMaxTries(1);
        config.setAllowInsecureHttp(true);
        try (AzureBlobStoreRegistry registry = registry(config)) {
            AzureBlobStore store = registry.store(null);
            assertThat(store.sasSigning()).isEqualTo(SasSigning.UNAVAILABLE);

            store.put(null, "sas/a.txt", bytes("via sas"), "text/plain", null);
            assertThat(store.get(null, "sas/a.txt", null, null).content()).isEqualTo(bytes("via sas"));
            assertThat(store.list(null, "sas/", null, null, null).blobs()).hasSize(1);
            store.copy(null, "sas/a.txt", null, "sas/b.txt", null, false, null, null);
            store.copy(null, "sas/b.txt", null, "sas/c.txt", null, true, null, null);
            assertThat(store.list(null, "sas/", null, null, null).blobs())
                    .extracting(AzureBlobResults.BlobSummary::key)
                    .containsExactly("sas/a.txt", "sas/c.txt");
            assertThat(store.delete(null, "sas/a.txt", null).deleted()).isTrue();

            assertThatThrownBy(() -> store.sas(null, "sas/c.txt", null, null, null, null))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("neither an account key nor an Azure identity");
        }
    }

    @Test
    void aSasTokenWithoutTheNeededPermissionIsRefusedByTheService() {
        String readOnly = AzuriteSupport.adminContainer(container)
                .generateSas(new BlobServiceSasSignatureValues(
                        OffsetDateTime.now(ZoneOffset.UTC).plusHours(1),
                        new BlobContainerSasPermission().setReadPermission(true)));
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setEndpoint(AzuriteSupport.endpoint());
        config.setSasToken(readOnly);
        config.setContainer(container);
        config.setMaxTries(1);
        config.setAllowInsecureHttp(true);
        try (AzureBlobStoreRegistry registry = registry(config)) {
            assertThatThrownBy(() -> registry.store(null).put(null, "ro.txt", bytes("x"), null, null))
                    .isInstanceOf(AzureBlobConnectorException.class)
                    .hasMessageContaining("403")
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain(readOnly));
        }
    }

    @Test
    void aConnectionStringWithOnlyASasCannotSignButCanBeUsed() {
        BlobContainerSasPermission all = new BlobContainerSasPermission()
                .setReadPermission(true)
                .setCreatePermission(true)
                .setWritePermission(true)
                .setListPermission(true);
        String token = AzuriteSupport.adminContainer(container)
                .generateSas(new BlobServiceSasSignatureValues(
                        OffsetDateTime.now(ZoneOffset.UTC).plusHours(1), all));
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setConnectionString("BlobEndpoint=" + AzuriteSupport.endpoint() + ";SharedAccessSignature=" + token);
        config.setContainer(container);
        config.setMaxTries(1);
        config.setAllowInsecureHttp(true);
        try (AzureBlobStoreRegistry registry = registry(config)) {
            AzureBlobStore store = registry.store(null);
            assertThat(store.sasSigning()).isEqualTo(SasSigning.UNAVAILABLE);
            store.put(null, "cssas/a.txt", bytes("ok"), null, null);
            assertThat(store.get(null, "cssas/a.txt", null, null).content()).isEqualTo(bytes("ok"));
        }
    }

    @Test
    void identityCredentialsAreChosenFromTheConfiguration() {
        AzureBlobStoreConfig secret = new AzureBlobStoreConfig();
        secret.setAccountName("contosodocs");
        secret.setTenantId("00000000-0000-0000-0000-000000000001");
        secret.setClientId("00000000-0000-0000-0000-000000000002");
        secret.setClientSecret("not-a-real-secret");
        assertThat(AzureBlobStore.tokenCredentialOf(secret)).isInstanceOf(ClientSecretCredential.class);

        AzureBlobStoreConfig managed = new AzureBlobStoreConfig();
        managed.setAccountName("contosodocs");
        managed.setManagedIdentity(true);
        managed.setClientId("00000000-0000-0000-0000-000000000003");
        assertThat(AzureBlobStore.tokenCredentialOf(managed)).isInstanceOf(ManagedIdentityCredential.class);

        AzureBlobStoreConfig chain = new AzureBlobStoreConfig();
        chain.setAccountName("contosodocs");
        assertThat(AzureBlobStore.tokenCredentialOf(chain)).isInstanceOf(DefaultAzureCredential.class);
    }

    @Test
    void identityStoresDeriveTheEndpointFromTheAccountAndSignWithAUserDelegationKey() {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setAccountName("contosodocs");
        config.setManagedIdentity(true);
        config.setContainer("docs");
        List<Duration> requestedLifetimes = new ArrayList<>();
        AzureBlobStore store = new AzureBlobStore("identity", config, (start, expiry) -> {
            requestedLifetimes.add(Duration.between(start, expiry));
            return new UserDelegationKey()
                    .setSignedObjectId("00000000-0000-0000-0000-0000000000aa")
                    .setSignedTenantId("00000000-0000-0000-0000-0000000000bb")
                    .setSignedStart(start)
                    .setSignedExpiry(expiry)
                    .setSignedService("b")
                    .setSignedVersion("2020-02-10")
                    .setValue(java.util.Base64.getEncoder().encodeToString(new byte[32]));
        });
        assertThat(store.sasSigning()).isEqualTo(SasSigning.USER_DELEGATION);

        SasResult sas = store.sas(null, "reports/q1.pdf", "GET", Duration.ofHours(2), null, "q1.pdf");

        assertThat(sas.userDelegation()).isTrue();
        URI uri = URI.create(sas.url());
        assertThat(uri.getHost()).isEqualTo("contosodocs.blob.core.windows.net");
        assertThat(uri.getPath()).isEqualTo("/docs/reports/q1.pdf");
        assertThat(uri.getQuery())
                .contains("skoid=00000000-0000-0000-0000-0000000000aa")
                .contains("sktid=00000000-0000-0000-0000-0000000000bb")
                .contains("sp=r")
                .contains("sr=b")
                .contains("sig=")
                .contains("rscd=attachment");
        // the key is requested for the lifetime of the SAS plus the clock skew allowance of its start
        assertThat(requestedLifetimes).hasSize(1);
        assertThat(requestedLifetimes.get(0)).isEqualTo(Duration.ofHours(2).plusMinutes(5));
    }

    @Test
    void aUserDelegationSasLivesAtMostSevenDays() {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setAccountName("contosodocs");
        config.setManagedIdentity(true);
        config.setContainer("docs");
        AzureBlobStore store = new AzureBlobStore("identity", config, (start, expiry) -> {
            throw new AssertionError("the key must not be requested for a refused lifetime");
        });

        assertThatThrownBy(() -> store.sas(null, "k", "GET", Duration.ofDays(8), null, null))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("at most 7 days");
    }

    @Test
    void anAccountKeySasHasNoSevenDayLimit() {
        try (AzureBlobStoreRegistry registry = registry(AzuriteSupport.storeConfig(container))) {
            SasResult sas = registry.store(null).sas(null, "long.txt", "GET", Duration.ofDays(30), null, null);
            assertThat(sas.expiresAt()).isAfter(java.time.Instant.now().plus(Duration.ofDays(29)));
        }
    }

    @Test
    void aFailingKeyRequestFailsTheSasCallLoudly() {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setAccountName("contosodocs");
        config.setManagedIdentity(true);
        config.setContainer("docs");
        AzureBlobStore store = new AzureBlobStore("identity", config, (start, expiry) -> {
            throw new IllegalStateException("token endpoint unreachable");
        });

        assertThatThrownBy(() -> store.sas(null, "k", "GET", null, null, null))
                .isInstanceOf(AzureBlobConnectorException.class)
                .hasMessageContaining("azure-blob://docs/k")
                .hasMessageContaining("token endpoint unreachable");
    }
}
