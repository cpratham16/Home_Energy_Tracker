package com.pratham.ingestion_service.energy;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

@Component
@ConditionalOnProperty(name = "mqtt.enabled", havingValue = "true")
class MqttRegistryToken {
    private final RestClient client;
    private final LinkedMultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    private Instant refreshAt = Instant.EPOCH;
    private String token;

    MqttRegistryToken(@Value("${mqtt.token-url}") String url,
                      @Value("${mqtt.registry-client-id}") String id,
                      @Value("${mqtt.registry-secret}") String secret) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(4000);
        client = RestClient.builder().requestFactory(factory).baseUrl(url).build();
        form.add("grant_type", "client_credentials");
        form.add("client_id", id);
        form.add("client_secret", secret);
    }

    synchronized String get() {
        Instant now = Instant.now();
        if (!now.isBefore(refreshAt)) {
            var result = client.post().body(form).retrieve().body(java.util.Map.class);
            if (result == null || !(result.get("access_token") instanceof String access)
                    || !(result.get("expires_in") instanceof Number ttl)) {
                throw new IllegalStateException("Invalid service token response");
            }
            token = access;
            refreshAt = now.plusSeconds(Math.max(0, ttl.longValue() - 30));
        }
        return token;
    }

    synchronized void invalidate() { refreshAt = Instant.EPOCH; }
}
