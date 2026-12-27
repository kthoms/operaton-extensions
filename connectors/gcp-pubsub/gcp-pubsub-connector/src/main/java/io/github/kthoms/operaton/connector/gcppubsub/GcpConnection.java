/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import com.google.api.gax.core.CredentialsProvider;
import com.google.api.gax.core.FixedCredentialsProvider;
import com.google.api.gax.core.NoCredentialsProvider;
import com.google.api.gax.grpc.GrpcTransportChannel;
import com.google.api.gax.grpc.InstantiatingGrpcChannelProvider;
import com.google.api.gax.retrying.RetrySettings;
import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.FixedTransportChannelProvider;
import com.google.api.gax.rpc.NotFoundException;
import com.google.api.gax.rpc.TransportChannelProvider;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.cloud.ServiceOptions;
import com.google.cloud.pubsub.v1.MessageReceiver;
import com.google.cloud.pubsub.v1.Publisher;
import com.google.cloud.pubsub.v1.Subscriber;
import com.google.cloud.pubsub.v1.SubscriptionAdminClient;
import com.google.cloud.pubsub.v1.SubscriptionAdminSettings;
import com.google.cloud.pubsub.v1.TopicAdminClient;
import com.google.cloud.pubsub.v1.TopicAdminSettings;
import com.google.cloud.pubsub.v1.stub.SubscriberStubSettings;
import com.google.pubsub.v1.ProjectSubscriptionName;
import com.google.pubsub.v1.Subscription;
import com.google.pubsub.v1.Topic;
import com.google.pubsub.v1.TopicName;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Failures;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Tls;
import io.grpc.ManagedChannel;
import io.grpc.netty.shaded.io.grpc.netty.NettyChannelBuilder;
import io.grpc.netty.shaded.io.netty.handler.ssl.SslContext;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One configured Google Cloud connection: the credentials and channel settings from which publishers, subscribers and
 * admin clients are created. Instances are created by {@link GcpConnectionRegistry}.
 *
 * <p>Publishers are cached per topic (a Pub/Sub {@link Publisher} is bound to one topic, batches and keeps ordering
 * state) and shut down by {@link #close()}. Subscribers are created by the caller, which owns them. Topic and
 * subscription names are resolved against the connection's project.
 *
 * <p>Thread-safe: publishers live in a concurrent map and are created atomically; everything else is immutable.
 */
public final class GcpConnection implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GcpConnection.class);
    private static final long SHUTDOWN_SECONDS = 30;

    private final String name;
    private final GcpConnectionConfig config;
    private final CredentialsProvider credentials;
    private final SslContext tls;
    private final ConcurrentMap<TopicName, Publisher> publishers = new ConcurrentHashMap<>();
    // Channels of the emulator path: the Google clients do not close a channel they were given
    // (FixedTransportChannelProvider#shouldAutoClose is false), so the connection closes them.
    private final ConcurrentMap<Publisher, ManagedChannel> publisherChannels = new ConcurrentHashMap<>();
    private final java.util.List<ManagedChannel> channels = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final java.util.function.Consumer<Publisher.Builder> publisherSettings;
    private volatile boolean closed;

    GcpConnection(String name, GcpConnectionConfig config) {
        this(name, config, builder -> {});
    }

    /** As above, with extra settings applied to every publisher builder last (a seam for tests only). */
    GcpConnection(
            String name, GcpConnectionConfig config, java.util.function.Consumer<Publisher.Builder> publisherSettings) {
        this.name = name;
        this.config = config;
        this.credentials = credentialsOf(name, config);
        this.tls = Tls.context(name, config);
        this.publisherSettings = java.util.Objects.requireNonNull(publisherSettings, "publisherSettings");
    }

    /** The name this connection is configured under. */
    public String name() {
        return name;
    }

    /** The connection's configuration (read only by convention; never modify it). */
    public GcpConnectionConfig config() {
        return config;
    }

    /**
     * The topic for a short name (resolved in the connection's project) or a full name.
     *
     * @throws GcpPubSubException when the name is blank or malformed, or a short name cannot be resolved to a project
     */
    public TopicName topic(String topic) {
        String[] parts = resource(topic, "topics", "topic");
        return TopicName.of(parts[0], parts[1]);
    }

    /**
     * The subscription for a short name (resolved in the connection's project) or a full name.
     *
     * @throws GcpPubSubException when the name is blank or malformed, or a short name cannot be resolved to a project
     */
    public ProjectSubscriptionName subscription(String subscription) {
        String[] parts = resource(subscription, "subscriptions", "subscription");
        return ProjectSubscriptionName.of(parts[0], parts[1]);
    }

    private String[] resource(String value, String collection, String what) {
        if (value == null || value.isBlank()) {
            throw new GcpPubSubException("Google Cloud connection '" + name + "': a " + what + " name is required");
        }
        String text = value.trim();
        if (text.startsWith("projects/")) {
            String[] segments = text.split("/", -1);
            if (segments.length != 4
                    || !segments[2].equals(collection)
                    || segments[1].isEmpty()
                    || segments[3].isEmpty()) {
                throw new GcpPubSubException("Google Cloud connection '" + name + "': the " + what
                        + " name is not valid, expected projects/<project>/" + collection + "/<" + what + ">");
            }
            return new String[] {segments[1], segments[3]};
        }
        if (text.contains("/")) {
            throw new GcpPubSubException("Google Cloud connection '" + name + "': the " + what
                    + " name is not valid, expected a short name or projects/<project>/" + collection + "/<" + what
                    + ">");
        }
        return new String[] {projectId(), text};
    }

    /**
     * The project of short names: the configured one, else the project of the environment (Application Default
     * Credentials, {@code GOOGLE_CLOUD_PROJECT}, gcloud configuration).
     *
     * @throws GcpPubSubException when neither is available
     */
    public String projectId() {
        if (config.getProjectId() != null) {
            return config.getProjectId();
        }
        String detected = ServiceOptions.getDefaultProjectId();
        if (detected == null || detected.isBlank()) {
            throw new GcpPubSubException("Google Cloud connection '" + name + "': no project-id configured and none"
                    + " found in the environment; set project-id or use full resource names");
        }
        return detected;
    }

    /**
     * The publisher of a topic, created on first use and shared afterwards. Message ordering is enabled on it, so a
     * message may carry an ordering key.
     *
     * @throws GcpPubSubException when the connection is closed or the publisher cannot be created
     */
    public Publisher publisher(TopicName topic) {
        if (closed) {
            throw new GcpPubSubException("Google Cloud connection '" + name + "' is closed");
        }
        Publisher publisher = publishers.computeIfAbsent(topic, this::createPublisher);
        if (closed) {
            // close() ran between the check and the insert and may have missed this publisher: shut it down here
            // the remove decides who shuts the publisher down: close() removes every publisher it stops the same way
            if (publishers.remove(topic, publisher)) {
                shutdownPublisher(publisher, "operaton-pubsub-close");
            }
            channels.forEach(ManagedChannel::shutdown);
            throw new GcpPubSubException("Google Cloud connection '" + name + "' is closed");
        }
        return publisher;
    }

    /**
     * Takes a publisher out of use whose publish never completed: it is removed from the cache (the next {@link
     * #publisher(TopicName)} creates a new one) and shut down on its own thread. Does nothing, and returns {@code
     * false}, when it is not the cached publisher of the topic any more (replaced before, or the connection is closed).
     */
    public boolean discardPublisher(TopicName topic, Publisher stuck) {
        if (!publishers.remove(topic, stuck)) {
            return false;
        }
        ManagedChannel channel = publisherChannels.remove(stuck);
        Thread stopper = shutdownPublisher(stuck, "operaton-pubsub-discard-" + name);
        // the shutdown of a publisher that holds a message waits for it without a bound: after a bounded wait the
        // channel is torn down, which fails what is outstanding and lets the shutdown end
        Thread reaper = new Thread(
                () -> {
                    try {
                        stopper.join(TimeUnit.SECONDS.toMillis(SHUTDOWN_SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    if (stopper.isAlive()) {
                        LOG.warn(
                                "A discarded publisher of Google Cloud connection '{}' did not shut down within {}"
                                        + " seconds; its channel is closed",
                                name,
                                SHUTDOWN_SECONDS);
                    }
                    if (channel != null) {
                        channels.remove(channel);
                        channel.shutdownNow();
                    }
                },
                "operaton-pubsub-discard-reaper-" + name);
        reaper.setDaemon(true);
        reaper.start();
        return true;
    }

    /** Whether {@link #close()} was called. */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Shuts the publisher down on its own thread (the shutdown waits for outstanding messages without a bound). A
     * failure is logged here, never left to the thread's uncaught-exception handler: the publisher is shared, so a
     * caller that shut it down itself makes this shutdown fail with "already shut-down".
     */
    private Thread shutdownPublisher(Publisher publisher, String threadName) {
        Thread stopper = new Thread(
                () -> {
                    try {
                        publisher.shutdown();
                    } catch (RuntimeException e) {
                        LOG.warn(
                                "Cannot shut down a publisher of Google Cloud connection '{}': {}",
                                name,
                                Failures.reason(e),
                                e);
                    }
                },
                threadName);
        stopper.setDaemon(true);
        stopper.start();
        return stopper;
    }

    private Publisher createPublisher(TopicName topic) {
        ManagedChannel channel = null;
        try {
            // The publish timeout bounds the whole publish, retries included. The default batching delay (1 ms) is
            // kept for messages without an ordering key: the synchronous publish of this connector waits for the batch
            // anyway. A message with an ordering key is sent at once (see MessageSender#publishAtOnce).
            java.time.Duration timeout = config.getPublishTimeout();
            RetrySettings retry = RetrySettings.newBuilder()
                    .setInitialRetryDelayDuration(java.time.Duration.ofMillis(100))
                    .setRetryDelayMultiplier(4)
                    .setMaxRetryDelayDuration(min(timeout, java.time.Duration.ofSeconds(60)))
                    .setInitialRpcTimeoutDuration(min(timeout, java.time.Duration.ofSeconds(5)))
                    .setRpcTimeoutMultiplier(2)
                    .setMaxRpcTimeoutDuration(min(timeout, java.time.Duration.ofSeconds(60)))
                    .setTotalTimeoutDuration(timeout)
                    .build();
            Publisher.Builder builder = Publisher.newBuilder(topic)
                    .setEnableMessageOrdering(true)
                    .setRetrySettings(retry)
                    .setCredentialsProvider(credentials);
            channel = applyChannel(builder::setChannelProvider, builder::setEndpoint);
            publisherSettings.accept(builder);
            Publisher publisher = builder.build();
            if (channel != null) {
                channels.add(channel);
                publisherChannels.put(publisher, channel);
            }
            return publisher;
        } catch (IOException | RuntimeException e) {
            if (channel != null) {
                channel.shutdownNow();
            }
            throw new GcpPubSubException(
                    "Cannot create the publisher for topic '" + topic + "' (Google Cloud connection '" + name + "'): "
                            + Failures.reason(e),
                    e);
        }
    }

    private static java.time.Duration min(java.time.Duration a, java.time.Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    /**
     * Creates a subscriber for a subscription; the caller owns it and stops it.
     *
     * @param subscription the subscription
     * @param receiver receives the messages
     * @param configure adjusts the builder (flow control, parallel pull count, ack extension)
     * @return the subscriber, not started
     * @throws GcpPubSubException when the connection is closed or the subscriber cannot be created
     */
    public Subscriber newSubscriber(
            ProjectSubscriptionName subscription,
            MessageReceiver receiver,
            java.util.function.Consumer<Subscriber.Builder> configure) {
        if (closed) {
            throw new GcpPubSubException("Google Cloud connection '" + name + "' is closed");
        }
        ManagedChannel channel = null;
        try {
            Subscriber.Builder builder =
                    Subscriber.newBuilder(subscription, receiver).setCredentialsProvider(credentials);
            channel = applyChannel(builder::setChannelProvider, builder::setEndpoint);
            configure.accept(builder);
            Subscriber subscriber = builder.build();
            if (channel != null) {
                channels.add(channel);
            }
            return subscriber;
        } catch (RuntimeException e) {
            if (channel != null) {
                channel.shutdownNow();
            }
            throw new GcpPubSubException(
                    "Cannot create the subscriber for subscription '" + subscription + "' (Google Cloud connection '"
                            + name + "'): " + Failures.reason(e),
                    e);
        }
    }

    /**
     * Reads a subscription, to fail at startup when it does not exist or is not readable.
     *
     * @throws GcpPubSubException when the subscription does not exist, access is denied or the service is unreachable
     */
    public Subscription readSubscription(ProjectSubscriptionName subscription) {
        ManagedChannel channel = null;
        try {
            SubscriptionAdminSettings.Builder settings =
                    SubscriptionAdminSettings.newBuilder().setCredentialsProvider(credentials);
            channel = applyChannel(settings::setTransportChannelProvider, settings::setEndpoint);
            try (SubscriptionAdminClient admin = SubscriptionAdminClient.create(settings.build())) {
                return admin.getSubscription(subscription);
            }
        } catch (NotFoundException e) {
            throw new GcpPubSubException(
                    "Subscription '" + subscription + "' does not exist (Google Cloud connection '" + name + "')", e);
        } catch (ApiException | IOException e) {
            throw new GcpPubSubException(
                    "Cannot read subscription '" + subscription + "' (Google Cloud connection '" + name + "'): "
                            + Failures.reason(e),
                    e);
        } finally {
            if (channel != null) {
                channel.shutdownNow();
            }
        }
    }

    /**
     * Reads a topic, to fail at startup for a dead-letter topic that is missing or unsuitable.
     *
     * @return the topic as the service has it
     * @throws GcpPubSubException when the topic does not exist, access is denied or the service is unreachable
     */
    public Topic requireTopic(TopicName topic) {
        ManagedChannel channel = null;
        try {
            TopicAdminSettings.Builder settings =
                    TopicAdminSettings.newBuilder().setCredentialsProvider(credentials);
            channel = applyChannel(settings::setTransportChannelProvider, settings::setEndpoint);
            try (TopicAdminClient admin = TopicAdminClient.create(settings.build())) {
                return admin.getTopic(topic);
            }
        } catch (NotFoundException e) {
            throw new GcpPubSubException(
                    "Topic '" + topic + "' does not exist (Google Cloud connection '" + name + "')", e);
        } catch (ApiException | IOException e) {
            throw new GcpPubSubException(
                    "Cannot read topic '" + topic + "' (Google Cloud connection '" + name + "'): " + Failures.reason(e),
                    e);
        } finally {
            if (channel != null) {
                channel.shutdownNow();
            }
        }
    }

    /**
     * Sets the channel or the endpoint on a client builder: for the emulator a fresh channel per client (plain text,
     * or TLS when a trust store or key store is configured), for the service the default channel with the configured
     * endpoint and, when configured, the custom TLS context.
     *
     * @return the channel created for the emulator, which the caller must close (the client does not), else {@code
     *     null}
     */
    private ManagedChannel applyChannel(
            java.util.function.Consumer<TransportChannelProvider> channelSetter,
            java.util.function.Consumer<String> endpointSetter) {
        if (config.getEmulatorHost() != null) {
            // the client does not close a channel it was given (FixedTransportChannelProvider#shouldAutoClose is
            // false), so every client gets its own and the caller closes it
            NettyChannelBuilder channelBuilder = NettyChannelBuilder.forTarget(config.getEmulatorHost());
            ManagedChannel channel =
                    (tls != null ? channelBuilder.sslContext(tls) : channelBuilder.usePlaintext()).build();
            channelSetter.accept(FixedTransportChannelProvider.create(GrpcTransportChannel.create(channel)));
            return channel;
        } else if (tls != null) {
            InstantiatingGrpcChannelProvider.Builder provider =
                    SubscriberStubSettings.defaultGrpcTransportProviderBuilder()
                            .setMaxInboundMessageSize(20 * 1024 * 1024)
                            .setChannelConfigurator(builder -> {
                                if (!(builder instanceof NettyChannelBuilder netty)) {
                                    throw new GcpPubSubException("Google Cloud connection '" + name
                                            + "': custom TLS needs the Netty channel of the Pub/Sub client");
                                }
                                return netty.sslContext(tls);
                            });
            if (config.getEndpoint() != null) {
                provider.setEndpoint(config.getEndpoint());
            }
            channelSetter.accept(provider.build());
        } else if (config.getEndpoint() != null) {
            endpointSetter.accept(config.getEndpoint());
        }
        return null;
    }

    /** The emulator channels the connection still has to close, for tests. */
    java.util.List<ManagedChannel> channels() {
        return java.util.List.copyOf(channels);
    }

    @Override
    public void close() {
        closed = true;
        // Publisher.shutdown() waits for every outstanding message without a bound, so it runs on its own thread
        java.util.List<Thread> stoppers = new java.util.ArrayList<>();
        // a publisher is shut down by whoever removes it from the map, so a second close() or a publisher() call that
        // races this one never shuts the same publisher down again
        for (TopicName topic : java.util.List.copyOf(publishers.keySet())) {
            Publisher publisher = publishers.remove(topic);
            if (publisher != null) {
                stoppers.add(shutdownPublisher(publisher, "operaton-pubsub-close-" + name));
            }
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SHUTDOWN_SECONDS);
        for (Thread stopper : stoppers) {
            try {
                stopper.join(Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            if (stopper.isAlive()) {
                LOG.warn(
                        "A publisher of Google Cloud connection '{}' did not shut down within {} seconds; messages"
                                + " still in flight may be lost",
                        name,
                        SHUTDOWN_SECONDS);
            }
        }
        for (ManagedChannel channel : channels) {
            channel.shutdown();
        }
        for (ManagedChannel channel : channels) {
            try {
                if (!channel.awaitTermination(5, TimeUnit.SECONDS)) {
                    channel.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                channel.shutdownNow();
            }
        }
    }

    private static CredentialsProvider credentialsOf(String name, GcpConnectionConfig config) {
        if (config.getEmulatorHost() != null) {
            return NoCredentialsProvider.create();
        }
        if (config.getCredentialsFile() != null) {
            try (InputStream in = Files.newInputStream(Path.of(config.getCredentialsFile()))) {
                // a service-account key is what credentials-file promises; other credential types (external accounts
                // that fetch tokens from URLs or run executables, user credentials) are rejected
                return FixedCredentialsProvider.create(ServiceAccountCredentials.fromStream(in));
            } catch (IOException e) {
                throw new GcpPubSubException(
                        "Google Cloud connection '" + name + "': cannot read the credentials-file '"
                                + config.getCredentialsFile() + "': "
                                + e.getClass().getSimpleName(),
                        e);
            }
        }
        try {
            return FixedCredentialsProvider.create(GoogleCredentials.getApplicationDefault());
        } catch (IOException e) {
            throw new GcpPubSubException(
                    "Google Cloud connection '" + name + "': no Application Default Credentials found; set"
                            + " credentials-file, GOOGLE_APPLICATION_CREDENTIALS or run on Google Cloud",
                    e);
        }
    }
}
