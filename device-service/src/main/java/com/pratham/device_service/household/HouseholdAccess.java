package com.pratham.device_service.household;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@Component
class HouseholdAccess {
    private final RestClient users;
    record Membership(String id, String role, Integer billingCycleDay) {}

    HouseholdAccess(@Value("${household.service.url}") String url) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(4000);
        users = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    // Recheck membership on every request so revocation takes effect with an existing token.
    Membership check(Jwt jwt, String home, boolean write) {
        Membership result;
        try {
            result = users.get().uri("/api/v1/households/{id}", home)
                    .headers(h -> h.setBearerAuth(jwt.getTokenValue()))
                    .retrieve().body(Membership.class);
        } catch (RestClientResponseException e) {
            switch (e.getStatusCode().value()) {
                case 401, 403, 404 -> throw new ResponseStatusException(NOT_FOUND);
                default -> throw new ResponseStatusException(SERVICE_UNAVAILABLE);
            }
        } catch (RestClientException e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        }
        if (result == null || !home.equals(result.id()) || result.role() == null) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        }
        switch (result.role()) {
            case "OWNER", "ADMIN" -> { }
            case "MEMBER", "VIEWER" -> {
                if (write) throw new ResponseStatusException(FORBIDDEN);
            }
            default -> throw new ResponseStatusException(FORBIDDEN);
        }
        return result;
    }
}
