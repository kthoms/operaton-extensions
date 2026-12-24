/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.spring;

import io.github.kthoms.operaton.connector.ical.IcalConnectorPlugin;
import io.github.kthoms.operaton.connector.ical.calendar.CalendarSource;
import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import io.github.kthoms.operaton.connector.ical.calendar.Settings;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/** Properties under {@code operaton.extensions.connector.ical}. */
@ConfigurationProperties(IcalConnectorProperties.PREFIX)
public class IcalConnectorProperties {

    /** The property prefix of the connector. */
    public static final String PREFIX = "operaton.extensions.connector.ical";

    /** Whether the iCalendar connector is configured. */
    private boolean enabled = true;

    /** The largest calendar accepted as input, downloaded or produced. */
    private DataSize maxDocumentSize = DataSize.ofBytes(Settings.DEFAULT_MAX_DOCUMENT_BYTES);

    /** The largest number of events of a calendar that is read. */
    private int maxEvents = Settings.DEFAULT_MAX_EVENTS;

    /** The largest number of occurrences of one expansion or free and busy calculation. */
    private int maxOccurrences = Settings.DEFAULT_MAX_OCCURRENCES;

    /** The longest window of an expansion or free and busy calculation in days, at most 36600. */
    private int maxWindowDays = Settings.DEFAULT_MAX_WINDOW_DAYS;

    /** The longest wait for a connection to a calendar server. */
    private Duration connectTimeout = Settings.DEFAULT_CONNECT_TIMEOUT;

    /** The longest a download takes, from the request to the last byte of the body, redirects included. */
    private Duration requestTimeout = Settings.DEFAULT_REQUEST_TIMEOUT;

    /**
     * The hosts a download may call: exact host names or {@code *.suffix} patterns (the suffix itself is not matched).
     * Empty switches downloads off.
     */
    private List<String> allowedHosts = new ArrayList<>();

    /** Whether http URLs are accepted next to https. */
    private boolean allowInsecureHttp;

    /** The longest text stored as a string variable, 1 to 4000; a longer text becomes a JSON object value. */
    private int stringVariableLimit = Settings.defaults().stringVariableLimit();

    /** The PRODID of the calendars the connector creates. */
    private String prodId = Settings.DEFAULT_PROD_ID;

    /**
     * Named calendar sources: the URL of a calendar or CalDAV collection with optional credentials, which a process
     * uses by name ({@code source} parameter). The URL must be on {@code allowed-hosts}.
     */
    private Map<String, Source> calendarSources = new LinkedHashMap<>();

    /** One calendar source. The secrets are hidden in {@link #toString()}. */
    public static class Source {

        /** The address of the calendar file (GET) or of the CalDAV calendar collection (REPORT). */
        private String url;

        /** How to authenticate: none, basic or bearer. */
        private String auth = "none";

        /** The user name of basic auth. */
        private String username;

        /** The password of basic auth. */
        private String password;

        /** The token of bearer auth. */
        private String token;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getAuth() {
            return auth;
        }

        public void setAuth(String auth) {
            this.auth = auth;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getToken() {
            return token;
        }

        public void setToken(String token) {
            this.token = token;
        }

        CalendarSource toCalendarSource(String name) {
            if (password != null && token != null) {
                throw new IcalOperationException(
                        "The calendar source '%s' has both a password and a token".formatted(name));
            }
            return new CalendarSource(
                    name, url, CalendarSource.Auth.parse(auth), username, password != null ? password : token);
        }

        @Override
        public String toString() {
            return "Source[auth=%s, url=<hidden>, username=%s, password=%s, token=%s]"
                    .formatted(
                            auth,
                            username == null ? "none" : "***",
                            password == null ? "none" : "***",
                            token == null ? "none" : "***");
        }
    }

    /**
     * The plugin these properties configure.
     *
     * @throws IcalOperationException when a calendar source has both a password and a token, or is otherwise invalid
     */
    public IcalConnectorPlugin toPlugin() {
        IcalConnectorPlugin plugin = new IcalConnectorPlugin();
        plugin.setMaxDocumentBytes(maxDocumentSize.toBytes());
        plugin.setMaxEvents(maxEvents);
        plugin.setMaxOccurrences(maxOccurrences);
        plugin.setMaxWindowDays(maxWindowDays);
        plugin.setConnectTimeoutMillis(connectTimeout.toMillis());
        plugin.setRequestTimeoutMillis(requestTimeout.toMillis());
        plugin.setAllowedHosts(String.join(",", allowedHosts));
        plugin.setAllowInsecureHttp(allowInsecureHttp);
        plugin.setStringVariableLimit(stringVariableLimit);
        plugin.setProdId(prodId);
        calendarSources.forEach((name, source) -> plugin.addCalendarSource(source.toCalendarSource(name)));
        return plugin;
    }

    public Map<String, Source> getCalendarSources() {
        return calendarSources;
    }

    public void setCalendarSources(Map<String, Source> calendarSources) {
        this.calendarSources = calendarSources;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public DataSize getMaxDocumentSize() {
        return maxDocumentSize;
    }

    public void setMaxDocumentSize(DataSize maxDocumentSize) {
        this.maxDocumentSize = maxDocumentSize;
    }

    public int getMaxEvents() {
        return maxEvents;
    }

    public void setMaxEvents(int maxEvents) {
        this.maxEvents = maxEvents;
    }

    public int getMaxOccurrences() {
        return maxOccurrences;
    }

    public void setMaxOccurrences(int maxOccurrences) {
        this.maxOccurrences = maxOccurrences;
    }

    public int getMaxWindowDays() {
        return maxWindowDays;
    }

    public void setMaxWindowDays(int maxWindowDays) {
        this.maxWindowDays = maxWindowDays;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    public List<String> getAllowedHosts() {
        return allowedHosts;
    }

    public void setAllowedHosts(List<String> allowedHosts) {
        this.allowedHosts = allowedHosts;
    }

    public boolean isAllowInsecureHttp() {
        return allowInsecureHttp;
    }

    public void setAllowInsecureHttp(boolean allowInsecureHttp) {
        this.allowInsecureHttp = allowInsecureHttp;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public String getProdId() {
        return prodId;
    }

    public void setProdId(String prodId) {
        this.prodId = prodId;
    }
}
