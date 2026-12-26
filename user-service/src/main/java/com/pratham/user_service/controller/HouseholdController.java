package com.pratham.user_service.controller;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1/households")
public class HouseholdController {
    public record Create(String name) {}
    public record Profile(String name, String stateCode, String discomCode, String consumerCategory,
                          String scheduleType, BigDecimal sanctionedLoadKw, String phaseType,
                          Integer billingCycleDay, String tariffProfile) {}
    public record Home(String id, String name, String role, String stateCode, String discomCode,
                       String consumerCategory, String scheduleType, BigDecimal sanctionedLoadKw,
                       String phaseType, Integer billingCycleDay, String tariffProfile) {}
    public record Member(String subjectId, Role role) {}
    public enum Role { OWNER, ADMIN, MEMBER, VIEWER }

    private final JdbcClient db;
    private static final String VISIBLE = """
            SELECT h.*, m.member_role AS role FROM household h
            JOIN household_member m ON h.id = m.household_id
            WHERE m.active = TRUE AND m.subject_id = :subject
            """;

    public HouseholdController(JdbcClient db) {
        this.db = db;
    }

    private String subject(Jwt jwt) {
        if (jwt.getSubject() == null || jwt.getSubject().isBlank() || jwt.getSubject().length() > 255) {
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        return jwt.getSubject();
    }

    private String text(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        return value.strip();
    }

    @PostMapping
    @ResponseStatus(CREATED)
    @Transactional
    public Home create(@AuthenticationPrincipal Jwt jwt, @RequestBody Create request) {
        String owner = subject(jwt);
        UUID id = UUID.randomUUID();
        db.sql("INSERT INTO household(id, name) VALUES (?, ?)").params(id.toString(), text(request.name(), 100)).update();
        db.sql("INSERT INTO household_member(household_id, subject_id, member_role) VALUES (?, ?, 'OWNER')")
                .params(id.toString(), owner).update();
        return get(jwt, id);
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
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    private void manage(Jwt jwt, UUID id, boolean ownerOnly) {
        String role = get(jwt, id).role();
        if (!role.equals("OWNER") && (ownerOnly || !role.equals("ADMIN"))) {
            throw new ResponseStatusException(FORBIDDEN);
        }
    }

    @PatchMapping("/{id}")
    @Transactional
    public Home update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Profile p) {
        manage(jwt, id, false);
        BigDecimal load = p.sanctionedLoadKw();
        Integer day = p.billingCycleDay();
        if ((load != null && (load.signum() <= 0 || load.scale() > 3 || load.compareTo(new BigDecimal("1000000")) >= 0))
                || (day != null && (day < 1 || day > 31))
                || (p.stateCode() != null && !p.stateCode().matches("[A-Z]{2}"))
                || (p.phaseType() != null && !List.of("SINGLE_PHASE", "THREE_PHASE").contains(p.phaseType()))) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        db.sql("""
                UPDATE household SET name=COALESCE(?, name), state_code=COALESCE(?, state_code),
                    discom_code=COALESCE(?, discom_code), consumer_category=COALESCE(?, consumer_category),
                    schedule_type=COALESCE(?, schedule_type), sanctioned_load_kw=COALESCE(?, sanctioned_load_kw),
                    phase_type=COALESCE(?, phase_type), billing_cycle_day=COALESCE(?, billing_cycle_day),
                    tariff_profile=COALESCE(?, tariff_profile) WHERE id=?
                """).params(optional(p.name(), 100), p.stateCode(), optional(p.discomCode(), 32),
                optional(p.consumerCategory(), 32), optional(p.scheduleType(), 32), load,
                p.phaseType(), day, optional(p.tariffProfile(), 64), id.toString()).update();
        return get(jwt, id);
    }

    private String optional(String value, int max) {
        return value == null ? null : text(value, max);
    }

    @GetMapping("/{id}/members")
    public List<Member> members(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        manage(jwt, id, false);
        return db.sql("""
                SELECT subject_id, member_role AS role FROM household_member
                WHERE household_id=? AND active=TRUE ORDER BY subject_id
                """).param(id.toString()).query(Member.class).list();
    }

    @PostMapping("/{id}/members")
    @ResponseStatus(CREATED)
    @Transactional
    public Member add(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Member member) {
        manage(jwt, id, true);
        String target = text(member.subjectId(), 255);
        if (member.role() == null || member.role() == Role.OWNER || !target.equals(member.subjectId())) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        int restored = db.sql("""
                UPDATE household_member SET active=TRUE, member_role=?
                WHERE household_id=? AND subject_id=? AND active=FALSE
                """).params(member.role().name(), id.toString(), target).update();
        if (restored == 0) {
            try {
                db.sql("INSERT INTO household_member(household_id,subject_id,member_role) VALUES (?,?,?)")
                        .params(id.toString(), target, member.role().name()).update();
            } catch (DuplicateKeyException e) {
                throw new ResponseStatusException(CONFLICT);
            }
        }
        return member;
    }

    @DeleteMapping("/{id}/members/{member}")
    @ResponseStatus(NO_CONTENT)
    @Transactional
    public void revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @PathVariable String member) {
        manage(jwt, id, true);
        if (member.equals(subject(jwt))) throw new ResponseStatusException(CONFLICT);
        int changed = db.sql("""
                UPDATE household_member SET active=FALSE WHERE household_id=? AND subject_id=?
                AND active=TRUE AND member_role <> 'OWNER'
                """).params(id.toString(), member).update();
        if (changed == 0) throw new ResponseStatusException(NOT_FOUND);
    }
}
