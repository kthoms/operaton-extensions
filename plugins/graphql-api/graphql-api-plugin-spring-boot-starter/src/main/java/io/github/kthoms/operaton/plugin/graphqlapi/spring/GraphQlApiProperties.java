/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.spring;

import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.plugin.graphql-api.*}. */
@ConfigurationProperties(prefix = "operaton.extensions.plugin.graphql-api")
public class GraphQlApiProperties {

    /** Switches the whole API off. */
    private boolean enabled = true;

    /** HTTP path of the endpoint; applies unless spring.graphql.http.path is set explicitly. */
    private String path = "/graphql";

    /** Page size of a list query that gives no maxResults. */
    private int defaultPageSize = 100;

    /** Largest maxResults a list query may ask for. */
    private int maxPageSize = 1000;

    /** Deepest selection nesting an operation may have; deeper operations are rejected before they run. */
    private int maxQueryDepth = 15;

    /**
     * Highest estimated cost of an operation (a field counts 1, a list field multiplies its sub-selection by
     * its maxResults); more is rejected before it runs.
     */
    private int maxQueryComplexity = 5000;

    /**
     * Class names an OBJECT variable may be set with through a mutation. Empty (default) rejects OBJECT input;
     * Java serialization is never accepted.
     */
    private Set<String> allowedObjectTypes = new LinkedHashSet<>();

    /**
     * Starts the API although the engine has authorization disabled; then every authenticated user can read and
     * change everything. Off by default: the engine refuses to start without authorization.
     */
    private boolean allowWithoutAuthorization;

    private final Authentication authentication = new Authentication();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    public int getDefaultPageSize() {
        return defaultPageSize;
    }

    public void setDefaultPageSize(int defaultPageSize) {
        this.defaultPageSize = defaultPageSize;
    }

    public int getMaxPageSize() {
        return maxPageSize;
    }

    public void setMaxPageSize(int maxPageSize) {
        this.maxPageSize = maxPageSize;
    }

    public int getMaxQueryDepth() {
        return maxQueryDepth;
    }

    public void setMaxQueryDepth(int maxQueryDepth) {
        this.maxQueryDepth = maxQueryDepth;
    }

    public int getMaxQueryComplexity() {
        return maxQueryComplexity;
    }

    public void setMaxQueryComplexity(int maxQueryComplexity) {
        this.maxQueryComplexity = maxQueryComplexity;
    }

    public Set<String> getAllowedObjectTypes() {
        return allowedObjectTypes;
    }

    public void setAllowedObjectTypes(Set<String> allowedObjectTypes) {
        this.allowedObjectTypes = allowedObjectTypes;
    }

    public boolean isAllowWithoutAuthorization() {
        return allowWithoutAuthorization;
    }

    public void setAllowWithoutAuthorization(boolean allowWithoutAuthorization) {
        this.allowWithoutAuthorization = allowWithoutAuthorization;
    }

    public Authentication getAuthentication() {
        return authentication;
    }

    public static class Authentication {

        private final Basic basic = new Basic();

        public Basic getBasic() {
            return basic;
        }
    }

    /** HTTP Basic against the engine's identity service; only used without Spring Security. */
    public static class Basic {

        /** Enables the Basic authentication filter when Spring Security is not on the classpath. */
        private boolean enabled = true;

        /** Realm of the WWW-Authenticate challenge. */
        private String realm = "Operaton GraphQL";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getRealm() {
            return realm;
        }

        public void setRealm(String realm) {
            this.realm = realm;
        }
    }
}
