package com.pratham.api_gateway.route;

import org.springframework.cloud.gateway.server.mvc.filter.CircuitBreakerFilterFunctions;
import org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.function.RequestPredicates;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

import java.net.URI;

import static org.springframework.cloud.gateway.server.mvc.filter.FilterFunctions.setPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

@Configuration
public class UserServiceRoutes {

    @Bean
    public RouterFunction<ServerResponse> userRoute(@Value("${user.service.url:http://localhost:8080}") String url) {
        return route("user-service")
                .route(RequestPredicates.path("/api/v1/user/**")
                        .or(RequestPredicates.path("/api/v1/households"))
                        .or(RequestPredicates.path("/api/v1/households/{id}"))
                        .or(RequestPredicates.path("/api/v1/households/{id}/members/**")), http())
                .before(uri(url))
                .filter(CircuitBreakerFilterFunctions.circuitBreaker(
                        "userServiceCircuitBreaker",
                        URI.create("forward:/fallbackRoute")
                ))
                .build();
    }

    @Bean
    public RouterFunction<ServerResponse> userFallbackRoute() {
        return route("fallbackRoute")
                .route(RequestPredicates.path("/fallbackRoute"),
        request-> ServerResponse.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body("User service is down"))
        .build();
    }

    @Bean
    public RouterFunction<ServerResponse> userServiceApiDocs(@Value("${user.service.url:http://localhost:8080}") String url) {
        return GatewayRouterFunctions.route("user-service-api-docs")
                .route(RequestPredicates.path("/docs/user-service/v3/api-docs"),
                        http())
                .before(uri(url))
                .filter(setPath("/v3/api-docs"))
                .build();
    }
}
