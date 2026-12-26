package com.pratham.alert_service.energy;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
class Access {
    record Home(UUID id, String role, Integer billingCycleDay, BigDecimal sanctionedLoadKw,
                String tariffProfile, String discomCode, String consumerCategory) {}
    record Device(long id, UUID deviceKey, UUID householdId, boolean active, String type) {}

    private final RestClient users;
    private final RestClient registry;

    Access(@Value("${household.service.url}") String userUrl, @Value("${registry.service.url}") String registryUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(4000);
        users = RestClient.builder().baseUrl(userUrl).requestFactory(factory).build();
        registry = RestClient.builder().baseUrl(registryUrl).requestFactory(factory).build();
    }

    private <T> T get(RestClient client, String path, Jwt jwt, Class<T> type) {
        try {
            T result = client.get().uri(path).headers(h -> h.setBearerAuth(jwt.getTokenValue())).retrieve().body(type);
            if (result == null) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
            return result;
        } catch (RestClientResponseException e) {
            throw new ResponseStatusException(e.getStatusCode().is4xxClientError() ? NOT_FOUND : SERVICE_UNAVAILABLE);
        } catch (RestClientException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        }
    }

    Home home(Jwt jwt, UUID id, boolean write) {
        Home home = get(users, "/api/v1/households/" + id, jwt, Home.class);
        if (!id.equals(home.id())) throw new ResponseStatusException(NOT_FOUND);
        if (write && !"OWNER".equals(home.role()) && !"ADMIN".equals(home.role())) {
            throw new ResponseStatusException(FORBIDDEN);
        }
        return home;
    }

    Device device(Jwt jwt, long id) {
        return get(registry, "/api/v1/devices/" + id, jwt, Device.class);
    }
}
