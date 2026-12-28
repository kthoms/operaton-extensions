/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical;

import io.github.kthoms.operaton.connector.ical.calendar.CalendarSource;
import io.github.kthoms.operaton.connector.ical.calendar.CalendarSources;
import io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService;
import io.github.kthoms.operaton.connector.ical.calendar.Settings;
import io.github.kthoms.operaton.connector.ical.connector.IcalConnector;
import io.github.kthoms.operaton.connector.ical.connector.IcalDelegate;
import io.github.kthoms.operaton.connector.ical.internal.ConnectSupport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Process engine plugin that configures the iCalendar integration of one engine: the limits, the download settings,
 * the {@code ical} connector and the {@link IcalDelegate}.
 *
 * <pre>{@code
 * IcalConnectorPlugin ical = new IcalConnectorPlugin();
 * ical.setAllowedHosts("calendar.example.com,*.cal.example.org");
 * configuration.getProcessEnginePlugins().add(ical);   // next to ConnectProcessEnginePlugin, any order
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${ical}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps one connector instance per JVM, but
 * the {@code ical} connector looks the plugin up in the engine that runs the call, so every engine of a JVM has its own
 * settings; an engine without the plugin gets the default settings (which allow no download). Every property is a
 * plain setter of a text or primitive type, so it can be set in XML configuration and in {@code bpm-platform.xml}. The
 * configuration is validated when the service is first requested, which {@code preInit} does: an invalid value stops
 * the engine from starting. The configuration is frozen from then on: a setter called after the service was created
 * throws an {@link IllegalStateException}. Thread-safe after configuration. The plugin holds no resource that needs
 * closing: the HTTP client of the downloads has no threads of its own beyond the JDK's daemon threads. Named calendar
 * sources (URL and optional Basic or Bearer credentials) are configured with {@link #addCalendarSource} or
 * {@link #setCalendarSources}; the credentials are kept in memory, hidden in {@code toString()} and never logged.
 */
public class IcalConnectorPlugin extends AbstractProcessEnginePlugin {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "ical";

    private static final Logger LOG = LoggerFactory.getLogger(IcalConnectorPlugin.class);

    private long maxDocumentBytes = Settings.DEFAULT_MAX_DOCUMENT_BYTES;
    private int maxEvents = Settings.DEFAULT_MAX_EVENTS;
    private int maxOccurrences = Settings.DEFAULT_MAX_OCCURRENCES;
    private int maxWindowDays = Settings.DEFAULT_MAX_WINDOW_DAYS;
    private long connectTimeoutMillis = Settings.DEFAULT_CONNECT_TIMEOUT.toMillis();
    private long requestTimeoutMillis = Settings.DEFAULT_REQUEST_TIMEOUT.toMillis();
    private List<String> allowedHosts = List.of();
    private boolean allowInsecureHttp;
    private int stringVariableLimit = Settings.defaults().stringVariableLimit();
    private String prodId = Settings.DEFAULT_PROD_ID;
    private final List<CalendarSource> calendarSources = new ArrayList<>();
    private boolean registerDelegateBean = true;

    private IcalService service;
    private IcalDelegate delegate;

    /** The largest calendar accepted as input, downloaded or produced in bytes; default 5 MiB; at most 2047 MB (2^31-9 bytes). */
    public synchronized void setMaxDocumentBytes(long maxDocumentBytes) {
        checkNotFrozen();
        this.maxDocumentBytes = maxDocumentBytes;
    }

    /** The largest number of events of a calendar that is read; default 5000. */
    public synchronized void setMaxEvents(int maxEvents) {
        checkNotFrozen();
        this.maxEvents = maxEvents;
    }

    /** The largest number of occurrences of one expansion or free and busy calculation; default 5000. */
    public synchronized void setMaxOccurrences(int maxOccurrences) {
        checkNotFrozen();
        this.maxOccurrences = maxOccurrences;
    }

    /** The longest window of an expansion or free and busy calculation in days; default 3660, at most 36600. */
    public synchronized void setMaxWindowDays(int maxWindowDays) {
        checkNotFrozen();
        this.maxWindowDays = maxWindowDays;
    }

    /** The longest wait for a connection to a calendar server in milliseconds; default 10000. */
    public synchronized void setConnectTimeoutMillis(long connectTimeoutMillis) {
        checkNotFrozen();
        this.connectTimeoutMillis = connectTimeoutMillis;
    }

    /**
     * The longest a download takes, request to last byte of the body, redirects included, in milliseconds; default
     * 30000.
     */
    public synchronized void setRequestTimeoutMillis(long requestTimeoutMillis) {
        checkNotFrozen();
        this.requestTimeoutMillis = requestTimeoutMillis;
    }

    /**
     * The hosts a download may call, comma-separated: exact host names or {@code *.suffix} patterns (the suffix itself
     * is not matched). Default none: downloads are off.
     */
    public synchronized void setAllowedHosts(String allowedHosts) {
        checkNotFrozen();
        this.allowedHosts = allowedHosts == null || allowedHosts.isBlank()
                ? List.of()
                : Arrays.stream(allowedHosts.split(",", -1)).toList();
    }

    /** Whether {@code http} URLs are accepted next to {@code https}; default {@code false}. */
    public synchronized void setAllowInsecureHttp(boolean allowInsecureHttp) {
        checkNotFrozen();
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /**
     * Adds a named calendar source: the URL of a calendar or a CalDAV collection and the credentials to send there.
     * The URL must be on the allowed hosts. A process names the source in its {@code source} parameter; the URL and
     * the secret are never taken from process data and never logged.
     *
     * @throws IcalOperationException when a source of that name exists
     */
    public synchronized void addCalendarSource(CalendarSource source) {
        checkNotFrozen();
        for (CalendarSource existing : calendarSources) {
            if (existing.name().equals(source.name())) {
                throw new IcalOperationException(
                        "The calendar source '%s' is configured twice".formatted(source.name()));
            }
        }
        calendarSources.add(source);
    }

    /**
     * Calendar sources as text, for XML configuration: lines of the properties format
     * {@code <name>.url}, {@code <name>.auth} ({@code none}, {@code basic} or {@code bearer}),
     * {@code <name>.username}, {@code <name>.password} and {@code <name>.token}. See {@link CalendarSources}. Adds to
     * the sources already added.
     */
    public synchronized void setCalendarSources(String calendarSources) {
        checkNotFrozen();
        CalendarSources.parse(calendarSources).forEach(this::addCalendarSource);
    }

    /**
     * The longest text the delegate stores as a string variable; longer text becomes a JSON object value (needs Spin
     * JSON). Default 2000, 1 to 4000.
     */
    public synchronized void setStringVariableLimit(int stringVariableLimit) {
        checkNotFrozen();
        this.stringVariableLimit = stringVariableLimit;
    }

    /** The PRODID of calendars the connector creates; default {@value Settings#DEFAULT_PROD_ID}. */
    public synchronized void setProdId(String prodId) {
        checkNotFrozen();
        this.prodId = prodId;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring).
     */
    public synchronized void setRegisterDelegateBean(boolean registerDelegateBean) {
        checkNotFrozen();
        this.registerDelegateBean = registerDelegateBean;
    }

    /**
     * The configured service; created and validated on first use.
     *
     * @throws io.github.kthoms.operaton.connector.ical.calendar.IcalOperationException when a setting is invalid (the
     *     plugin stays unfrozen, so the configuration can be corrected)
     */
    public synchronized IcalService getService() {
        if (service == null) {
            service = new IcalService(new Settings(
                    maxDocumentBytes,
                    maxEvents,
                    maxOccurrences,
                    maxWindowDays,
                    Duration.ofMillis(connectTimeoutMillis),
                    Duration.ofMillis(requestTimeoutMillis),
                    allowedHosts,
                    allowInsecureHttp,
                    stringVariableLimit,
                    prodId,
                    List.copyOf(calendarSources)));
            if (allowInsecureHttp) {
                LOG.warn(
                        "The iCalendar connector accepts http URLs (allowInsecureHttp): calendars are downloaded unencrypted");
            }
        }
        return service;
    }

    /** The delegate for {@code operaton:delegateExpression}; see {@link IcalDelegate}. */
    public synchronized IcalDelegate getDelegate() {
        if (delegate == null) {
            delegate = new IcalDelegate(getService());
        }
        return delegate;
    }

    @Override
    public void preInit(ProcessEngineConfigurationImpl configuration) {
        getService();
        if (registerDelegateBean) {
            Map<Object, Object> existing = configuration.getBeans();
            if (existing != null && existing.getClass().getSimpleName().equals("SpringBeanFactoryProxyMap")) {
                LOG.warn(
                        "The engine resolves expression beans from a Spring context: declare a bean '{}' of type {} there",
                        DELEGATE_BEAN,
                        IcalDelegate.class.getSimpleName());
            } else {
                Map<Object, Object> beans = new HashMap<>();
                if (existing != null) {
                    beans.putAll(existing);
                }
                beans.put(DELEGATE_BEAN, getDelegate());
                configuration.setBeans(beans);
            }
        }
    }

    @Override
    public void postProcessEngineBuild(ProcessEngine processEngine) {
        if (!ConnectSupport.available()) {
            LOG.info("Operaton Connect is not on the class path: the {} connector is not available", IcalConnector.ID);
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The iCalendar connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), getDelegate() or the engine start");
        }
    }
}
