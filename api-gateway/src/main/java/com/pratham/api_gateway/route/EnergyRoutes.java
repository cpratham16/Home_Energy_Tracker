package com.pratham.api_gateway.route;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.web.servlet.function.RequestPredicates.path;

@Configuration
class EnergyRoutes {
    @Bean
    RouterFunction<ServerResponse> telemetry(@Value("${ingestion.service.url:http://localhost:8082}") String url) {
        return route("telemetry").route(path("/api/v1/telemetry"), http()).before(uri(url)).build();
    }

    @Bean
    @org.springframework.core.annotation.Order(-10)
    RouterFunction<ServerResponse> analytics(@Value("${usage.service.url:http://localhost:8083}") String url) {
        return route("usage").route(path("/api/v1/households/{home}/energy/**")
                .or(path("/api/v1/households/{home}/bill-estimate"))
                .or(path("/api/v1/devices/{device}/energy/**"))
                .or(path("/api/v1/tariffs/**")), http()).before(uri(url)).build();
    }

    @Bean
    RouterFunction<ServerResponse> alerts(@Value("${alert.service.url:http://localhost:8084}") String url) {
        return route("alerts").route(path("/api/v1/households/{home}/alerts")
                .or(path("/api/v1/households/{home}/alert-rules"))
                .or(path("/api/v1/alert-rules/{rule}")), http()).before(uri(url)).build();
    }
}
