/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.spring;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.secrets-provider.*}; mapped one to one onto the plugin. */
@ConfigurationProperties("operaton.extensions.plugin.secrets-provider")
public class SecretsProviderProperties {

    /** Whether the plugin is registered. */
    private boolean enabled = true;
    /** The providers to ask, in order: environment, directory, vault. */
    private List<String> providers = new ArrayList<>(List.of("environment"));
    /** How long a resolved secret is cached; 0 disables the cache. */
    private Duration cacheTtl = Duration.ofMinutes(5);
    /** The environment provider. */
    private Environment environment = new Environment();
    /** The directory provider. */
    private Directory directory = new Directory();
    /** The Vault provider. */
    private Vault vault = new Vault();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getProviders() {
        return providers;
    }

    public void setProviders(List<String> providers) {
        this.providers = providers;
    }

    public Duration getCacheTtl() {
        return cacheTtl;
    }

    public void setCacheTtl(Duration cacheTtl) {
        this.cacheTtl = cacheTtl;
    }

    public Environment getEnvironment() {
        return environment;
    }

    public void setEnvironment(Environment environment) {
        this.environment = environment;
    }

    public Directory getDirectory() {
        return directory;
    }

    public void setDirectory(Directory directory) {
        this.directory = directory;
    }

    public Vault getVault() {
        return vault;
    }

    public void setVault(Vault vault) {
        this.vault = vault;
    }

    /** The {@code environment.*} group. */
    public static class Environment {

        /** Prefix of the environment variables; must not be blank. */
        private String prefix = "OPERATON_SECRET_";

        public String getPrefix() {
            return prefix;
        }

        public void setPrefix(String prefix) {
            this.prefix = prefix;
        }
    }

    /** The {@code directory.*} group. */
    public static class Directory {

        /** The secrets directory. */
        private String path;

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }
    }

    /** The {@code vault.*} group. {@link #toString()} hides the token. */
    public static class Vault {

        /** The Vault address, for example https://vault.example.org:8200. */
        private String address;
        /** Mount path of the KV version 2 secrets engine. */
        private String kvMount = "secret";
        /** token or kubernetes. */
        private String authMethod = "token";
        /** The Vault token, env:NAME or file:PATH. */
        private String token;
        /** Deadline of one Vault request, answer included. */
        private Duration requestTimeout = Duration.ofSeconds(10);
        /** Allow plain http to a host that is not loopback. */
        private boolean allowInsecureHttp = false;
        /** The {@code kubernetes.*} group. */
        private Kubernetes kubernetes = new Kubernetes();

        public String getAddress() {
            return address;
        }

        public void setAddress(String address) {
            this.address = address;
        }

        public String getKvMount() {
            return kvMount;
        }

        public void setKvMount(String kvMount) {
            this.kvMount = kvMount;
        }

        public String getAuthMethod() {
            return authMethod;
        }

        public void setAuthMethod(String authMethod) {
            this.authMethod = authMethod;
        }

        public String getToken() {
            return token;
        }

        public void setToken(String token) {
            this.token = token;
        }

        public Duration getRequestTimeout() {
            return requestTimeout;
        }

        public void setRequestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
        }

        public boolean isAllowInsecureHttp() {
            return allowInsecureHttp;
        }

        public void setAllowInsecureHttp(boolean allowInsecureHttp) {
            this.allowInsecureHttp = allowInsecureHttp;
        }

        public Kubernetes getKubernetes() {
            return kubernetes;
        }

        public void setKubernetes(Kubernetes kubernetes) {
            this.kubernetes = kubernetes;
        }

        @Override
        public String toString() {
            return "Vault[address=" + address + ", kvMount=" + kvMount + ", authMethod=" + authMethod + ", token="
                    + (token == null ? "none" : "***") + ", requestTimeout=" + requestTimeout
                    + ", allowInsecureHttp=" + allowInsecureHttp + ", kubernetes=" + kubernetes + "]";
        }
    }

    /** The {@code vault.kubernetes.*} group. */
    public static class Kubernetes {

        /** The Vault role. */
        private String role;
        /** Mount path of the Kubernetes auth method. */
        private String authMount = "kubernetes";
        /** The service account token file. */
        private String jwtPath = "/var/run/secrets/kubernetes.io/serviceaccount/token";

        public String getRole() {
            return role;
        }

        public void setRole(String role) {
            this.role = role;
        }

        public String getAuthMount() {
            return authMount;
        }

        public void setAuthMount(String authMount) {
            this.authMount = authMount;
        }

        public String getJwtPath() {
            return jwtPath;
        }

        public void setJwtPath(String jwtPath) {
            this.jwtPath = jwtPath;
        }

        @Override
        public String toString() {
            return "Kubernetes[role=" + role + ", authMount=" + authMount + ", jwtPath=" + jwtPath + "]";
        }
    }
}
