package com.pratham.ingestion_service.energy;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class TelemetryController {
    private final TelemetryPipeline pipeline;

    TelemetryController(TelemetryPipeline pipeline) { this.pipeline = pipeline; }

    @PostMapping("/api/v1/telemetry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, UUID> accept(@AuthenticationPrincipal Jwt jwt, @RequestBody TelemetryPipeline.Reading reading) {
        pipeline.publish(jwt.getTokenValue(), reading, null);
        return Map.of("eventId", reading.eventId());
    }
}
