package com.pratham.ingestion_service.energy;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.eclipse.paho.mqttv5.client.*;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.*;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;

@Component
@ConditionalOnProperty(name = "mqtt.enabled", havingValue = "true")
class MqttSubscriber implements MqttCallback {
    private static final Logger LOG = LoggerFactory.getLogger(MqttSubscriber.class);
    private final TelemetryPipeline pipeline;
    private final MqttRegistryToken tokens;
    private final MqttClient client;
    private final MqttConnectionOptions options = new MqttConnectionOptions();
    private final java.util.concurrent.ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private volatile boolean subscribed;

    MqttSubscriber(TelemetryPipeline pipeline, MqttRegistryToken tokens,
                   @Value("${mqtt.url:tcp://127.0.0.1:1883}") String url,
                   @Value("${mqtt.password}") String password) throws MqttException {
        this.pipeline = pipeline;
        this.tokens = tokens;
        client = new MqttClient(url, "het-ingestion", new MemoryPersistence());
        client.setCallback(this);
        client.setTimeToWait(8000);
        options.setUserName("het-ingestion");
        options.setPassword(password.getBytes(StandardCharsets.UTF_8));
        options.setConnectionTimeout(4);
        options.setKeepAliveInterval(15);
        options.setCleanStart(false);
        options.setSessionExpiryInterval(3600L);
    }

    @PostConstruct
    void start() {
        timer.scheduleWithFixedDelay(this::subscribe, 0, 5, TimeUnit.SECONDS);
    }

    private void subscribe() {
        try {
            if (!client.isConnected()) {
                subscribed = false;
                client.connect(options);
            }
            if (subscribed) return;
            var telemetry = new MqttSubscription("homes/+/devices/+/telemetry", 1);
            var availability = new MqttSubscription("homes/+/devices/+/availability", 1);
            telemetry.setRetainAsPublished(true);
            availability.setRetainAsPublished(true);
            var result = client.subscribe(new MqttSubscription[]{telemetry, availability});
            subscribed = Arrays.equals(result.getReasonCodes(), new int[]{1, 1});
            if (subscribed) LOG.info("MQTT subscriptions ready");
            else LOG.warn("MQTT subscription refused");
        } catch (MqttException | RuntimeException ex) {
            LOG.warn("MQTT connection unavailable, retrying ({})", ex.getClass().getSimpleName());
        }
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        MqttPayload payload;
        try {
            payload = MqttPayload.parse(topic, message.getPayload(), message.getQos(), message.isRetained());
        } catch (JacksonException | IllegalArgumentException ex) {
            LOG.warn("Rejected MQTT payload or topic");
            return;
        }
        // Paho acknowledges QoS 1 after return. Let transient failures disconnect
        // the persistent session for redelivery, but consume permanently invalid input.
        try {
            if (payload.reading() != null) {
                pipeline.publish(tokens.get(), payload.reading(), payload.household());
            } else {
                pipeline.availability(tokens.get(), payload.device(), payload.household(), payload.online());
            }
        } catch (ResponseStatusException ex) {
            int status = ex.getStatusCode().value();
            if (status == 401) tokens.invalidate();
            if (status != 400 && status != 403 && status != 404) throw ex;
            LOG.warn("Rejected MQTT message with status {}", status);
        }
    }

    @Override public void disconnected(MqttDisconnectResponse response) { subscribed = false; }
    @Override public void mqttErrorOccurred(MqttException ex) { LOG.warn("MQTT error {}", ex.getReasonCode()); }
    @Override public void deliveryComplete(IMqttToken token) {}
    @Override public void connectComplete(boolean reconnect, String uri) {}
    @Override public void authPacketArrived(int code, MqttProperties properties) {}

    @PreDestroy
    synchronized void stop() throws MqttException {
        timer.shutdownNow();
        try {
            if (client.isConnected()) client.disconnect(2000);
        } finally {
            client.close(true);
        }
    }
}
