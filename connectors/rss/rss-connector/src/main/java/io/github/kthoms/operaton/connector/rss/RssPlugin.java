/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss;

import io.github.kthoms.operaton.connector.rss.connector.RssConnector;
import io.github.kthoms.operaton.connector.rss.delegate.RssDelegate;
import io.github.kthoms.operaton.connector.rss.feed.FeedService;
import io.github.kthoms.operaton.connector.rss.feed.Settings;
import io.github.kthoms.operaton.connector.rss.internal.ConnectSupport;
import java.time.Duration;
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
 * Process engine plugin that configures the feed integration of one engine: the allowed hosts, the limits and
 * timeouts, the {@code rss-fetch} connector and the {@link RssDelegate}.
 *
 * <pre>{@code
 * RssPlugin rss = new RssPlugin();
 * rss.setAllowedHosts("www.example.com,*.feeds.example.org");
 * configuration.getProcessEnginePlugins().add(rss);   // next to ConnectProcessEnginePlugin, any order
 * }</pre>
 *
 * <p>The delegate is registered as the expression bean {@value #DELEGATE_BEAN} on engines that resolve beans from
 * {@code ProcessEngineConfigurationImpl#getBeans()} (use {@code operaton:delegateExpression="${rss}"}); Spring
 * applications get the same bean from the starter. The Operaton Connect SPI keeps one connector instance per JVM, but
 * the {@code rss-fetch} connector looks the plugin up in the engine that runs the call, so every engine of a JVM has
 * its own settings; an engine without the plugin gets the default settings (which allow no download). Every property
 * is a plain setter of a text or primitive type, so it can be set in XML configuration and in {@code bpm-platform.xml}
 * (the connector has no secrets). The configuration is validated when the service is first requested, which
 * {@code preInit} does: an invalid value stops the engine from starting. The configuration is frozen from then on: a
 * setter called after the service was created throws an {@link IllegalStateException}. Thread-safe after
 * configuration.
 *
 * <p>The plugin owns the {@link FeedService} it creates, and with it the executor threads of the HTTP client: {@link
 * #close()} it after the engine (the Spring Boot starter does so; a plain engine has no hook for it, the threads are
 * daemon threads). A closed plugin refuses use; closing is idempotent.
 */
public class RssPlugin extends AbstractProcessEnginePlugin implements AutoCloseable {

    /** Name of the delegate bean for {@code operaton:delegateExpression}. */
    public static final String DELEGATE_BEAN = "rss";

    private static final Logger LOG = LoggerFactory.getLogger(RssPlugin.class);

    private long maxFeedBytes = Settings.DEFAULT_MAX_FEED_BYTES;
    private int maxEntries = Settings.DEFAULT_MAX_ENTRIES;
    private long connectTimeoutMillis = Settings.DEFAULT_CONNECT_TIMEOUT.toMillis();
    private long requestTimeoutMillis = Settings.DEFAULT_REQUEST_TIMEOUT.toMillis();
    private List<String> allowedHosts = List.of();
    private boolean allowInsecureHttp;
    private int stringVariableLimit = Settings.defaults().stringVariableLimit();
    private boolean registerDelegateBean = true;

    private FeedService service;
    private RssDelegate delegate;
    private boolean closed;

    /**
     * The largest feed that is read, in bytes; default 5 MiB, 1 byte to 256 MiB.
     *
     * @param maxFeedBytes the limit
     */
    public synchronized void setMaxFeedBytes(long maxFeedBytes) {
        checkNotFrozen();
        this.maxFeedBytes = maxFeedBytes;
    }

    /**
     * The largest number of entries a feed may have; default 1000, 1 to 100000. A feed with more fails the call.
     *
     * @param maxEntries the limit
     */
    public synchronized void setMaxEntries(int maxEntries) {
        checkNotFrozen();
        this.maxEntries = maxEntries;
    }

    /**
     * The longest wait for a connection to a feed server in milliseconds; default 10000, at most 600000.
     *
     * @param connectTimeoutMillis the timeout
     */
    public synchronized void setConnectTimeoutMillis(long connectTimeoutMillis) {
        checkNotFrozen();
        this.connectTimeoutMillis = connectTimeoutMillis;
    }

    /**
     * The longest a download takes, request to last byte of the body, redirects included, in milliseconds; default
     * 30000, at most 600000.
     *
     * @param requestTimeoutMillis the timeout
     */
    public synchronized void setRequestTimeoutMillis(long requestTimeoutMillis) {
        checkNotFrozen();
        this.requestTimeoutMillis = requestTimeoutMillis;
    }

    /**
     * The hosts a download may call, comma-separated: exact host names or {@code *.suffix} patterns (the suffix itself
     * is not matched), each with an optional {@code :port}. Default none: downloads are off.
     *
     * @param allowedHosts the patterns
     */
    public synchronized void setAllowedHosts(String allowedHosts) {
        checkNotFrozen();
        this.allowedHosts = allowedHosts == null || allowedHosts.isBlank()
                ? List.of()
                : Arrays.stream(allowedHosts.split(",", -1)).toList();
    }

    /**
     * Whether {@code http} URLs are accepted next to {@code https}; default {@code false}.
     *
     * @param allowInsecureHttp the switch
     */
    public synchronized void setAllowInsecureHttp(boolean allowInsecureHttp) {
        checkNotFrozen();
        this.allowInsecureHttp = allowInsecureHttp;
    }

    /**
     * The longest text the delegate stores as a string variable; longer text becomes a JSON object value (needs Spin
     * JSON). Default 2000, 1 to 4000.
     *
     * @param stringVariableLimit the limit
     */
    public synchronized void setStringVariableLimit(int stringVariableLimit) {
        checkNotFrozen();
        this.stringVariableLimit = stringVariableLimit;
    }

    /**
     * Whether {@code preInit} exposes the delegate as the expression bean {@value #DELEGATE_BEAN} through
     * {@code ProcessEngineConfigurationImpl#getBeans()} (default). Set to {@code false} where expressions resolve
     * beans from a container (Spring).
     *
     * @param registerDelegateBean the switch
     */
    public synchronized void setRegisterDelegateBean(boolean registerDelegateBean) {
        checkNotFrozen();
        this.registerDelegateBean = registerDelegateBean;
    }

    /**
     * The configured service; created and validated on first use.
     *
     * @return the service
     * @throws RssConnectorException when a setting is invalid (the plugin stays unfrozen, so the configuration can be
     *     corrected)
     * @throws IllegalStateException when the plugin is {@link #close() closed}
     */
    public synchronized FeedService getService() {
        checkNotClosed();
        if (service == null) {
            service = new FeedService(new Settings(
                    maxFeedBytes,
                    maxEntries,
                    Duration.ofMillis(connectTimeoutMillis),
                    Duration.ofMillis(requestTimeoutMillis),
                    allowedHosts,
                    allowInsecureHttp,
                    stringVariableLimit));
            if (allowInsecureHttp) {
                LOG.warn("The RSS connector accepts http URLs (allowInsecureHttp): feeds are downloaded unencrypted");
            }
        }
        return service;
    }

    /**
     * The delegate for {@code operaton:delegateExpression}; see {@link RssDelegate}.
     *
     * @return the delegate
     */
    public synchronized RssDelegate getDelegate() {
        checkNotClosed();
        if (delegate == null) {
            delegate = new RssDelegate(getService());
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
                        RssDelegate.class.getSimpleName());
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
            LOG.info("Operaton Connect is not on the class path: the {} connector is not available", RssConnector.ID);
        }
    }

    /**
     * Closes the service this plugin created (the executor threads of its HTTP client); a download still running is
     * aborted. A closed plugin refuses {@link #getService()} and {@link #getDelegate()}, and the delegate it handed out
     * refuses calls. Idempotent.
     */
    @Override
    public void close() {
        FeedService toClose;
        synchronized (this) {
            closed = true;
            toClose = service;
        }
        if (toClose != null) {
            toClose.close();
        }
    }

    private void checkNotClosed() {
        if (closed) {
            throw new IllegalStateException("The RSS connector plugin is closed");
        }
    }

    private void checkNotFrozen() {
        if (service != null) {
            throw new IllegalStateException(
                    "The RSS connector configuration is frozen after the engine started: configure the plugin"
                            + " before getService(), getDelegate() or the engine start");
        }
    }
}
