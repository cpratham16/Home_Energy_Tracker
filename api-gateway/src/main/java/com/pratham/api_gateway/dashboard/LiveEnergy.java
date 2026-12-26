package com.pratham.api_gateway.dashboard;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.time.*;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import static org.springframework.http.HttpStatus.*;

@RestController
class LiveEnergy {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(4);
    private final Semaphore slots = new Semaphore(32);
    private final RestClient usage;

    LiveEnergy(@Value("${usage.service.url:http://localhost:8083}") String url) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        usage = RestClient.builder().baseUrl(url).requestFactory(factory).build();
        timer.setRemoveOnCancelPolicy(true);
    }

    private String snapshot(Jwt jwt, UUID home, int days) {
        if (jwt.getExpiresAt() == null || !Instant.now().isBefore(jwt.getExpiresAt())) {
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        LocalDate date = LocalDate.now(IST);
        // Usage rechecks the signed token and household membership on every snapshot.
        try {
            return usage.get().uri("/api/v1/households/{id}/energy/summary?from={from}&to={to}", home,
                            date.minusDays(days - 1).atStartOfDay(IST).toInstant(),
                            date.plusDays(1).atStartOfDay(IST).toInstant())
                    .headers(h -> h.setBearerAuth(jwt.getTokenValue())).retrieve().body(String.class);
        } catch (RestClientResponseException ex) {
            throw new ResponseStatusException(ex.getStatusCode());
        } catch (RestClientException ex) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        }
    }

    @GetMapping(value = "/api/v1/live/{home}", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID home,
                      @RequestParam(defaultValue = "1") int days) throws IOException {
        if (!List.of(1, 7, 30).contains(days)) throw new ResponseStatusException(BAD_REQUEST);
        if (!slots.tryAcquire()) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        var emitter = new SseEmitter(120_000L);
        try {
            // Fetch before committing the response so access failures retain their HTTP status.
            emitter.send(SseEmitter.event().data(snapshot(jwt, home, days)));
            var closed = new AtomicBoolean();
            var task = timer.scheduleWithFixedDelay(() -> {
                try {
                    emitter.send(SseEmitter.event().data(snapshot(jwt, home, days)));
                } catch (IOException | RuntimeException ex) {
                    emitter.complete();
                }
            }, 5, 5, TimeUnit.SECONDS);
            Runnable release = () -> {
                if (closed.compareAndSet(false, true)) {
                    task.cancel(false);
                    slots.release();
                }
            };
            emitter.onCompletion(release);
            emitter.onError(error -> release.run());
            emitter.onTimeout(() -> { release.run(); emitter.complete(); });
            return emitter;
        } catch (IOException | RuntimeException ex) {
            slots.release();
            throw ex;
        }
    }

    @PreDestroy
    void close() { timer.shutdownNow(); }
}
