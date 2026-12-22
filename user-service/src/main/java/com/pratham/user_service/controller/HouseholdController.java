package com.pratham.user_service.controller;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/households")
public class HouseholdController {
    public record Create(String name) {}
    public record Home(String id, String name, String role) {}

    private final JdbcClient db;
    private static final String VISIBLE = """
            SELECT h.id, h.name, m.member_role AS role
            FROM household h JOIN household_member m ON h.id = m.household_id
            WHERE m.active = TRUE AND m.subject_id = :subject
            """;

    public HouseholdController(JdbcClient db) {
        this.db = db;
    }

    private String subject(Jwt jwt) {
        if (jwt.getSubject() == null || jwt.getSubject().isBlank() || jwt.getSubject().length() > 255) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return jwt.getSubject();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Home create(@AuthenticationPrincipal Jwt jwt, @RequestBody Create request) {
        String owner = subject(jwt);
        String name = request.name() == null ? "" : request.name().strip();
        if (name.isEmpty() || name.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String id = UUID.randomUUID().toString();
        db.sql("INSERT INTO household(id, name) VALUES (?, ?)").params(id, name).update();
        db.sql("INSERT INTO household_member(household_id, subject_id, member_role) VALUES (?, ?, 'OWNER')")
                .params(id, owner).update();
        return new Home(id, name, "OWNER");
    }

    @GetMapping
    public List<Home> list(@AuthenticationPrincipal Jwt jwt) {
        return db.sql(VISIBLE + " ORDER BY h.name, h.id").param("subject", subject(jwt))
                .query(Home.class).list();
    }

    @GetMapping("/{id}")
    public Home get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return db.sql(VISIBLE + " AND h.id = :id").param("subject", subject(jwt))
                .param("id", id.toString()).query(Home.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
