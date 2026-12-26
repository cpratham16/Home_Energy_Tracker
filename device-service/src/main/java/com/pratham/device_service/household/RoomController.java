package com.pratham.device_service.household;

import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1")
class RoomController {
    record Room(String id, String householdId, String name) {}
    record Rename(String name) {}
    private final JdbcClient db;
    private final HouseholdAccess access;

    RoomController(JdbcClient db, HouseholdAccess access) {
        this.db = db;
        this.access = access;
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(CONFLICT)
    void conflict() {}

    static String name(String value) {
        if (value == null || value.isBlank() || value.strip().length() > 100) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        return value.strip();
    }

    private Room writable(Jwt jwt, UUID id) {
        Room room = db.sql("SELECT * FROM household_room WHERE id=?").param(id.toString())
                .query(Room.class).optional().orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        access.check(jwt, room.householdId(), true);
        return room;
    }

    @PostMapping("/households/{home}/rooms")
    @ResponseStatus(CREATED)
    Room create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID home, @RequestBody Rename input) {
        access.check(jwt, home.toString(), true);
        Room room = new Room(UUID.randomUUID().toString(), home.toString(), name(input.name()));
        db.sql("INSERT INTO household_room(id, household_id, name) VALUES (?,?,?)")
                .params(room.id(), room.householdId(), room.name()).update();
        return room;
    }

    @GetMapping("/households/{home}/rooms")
    List<Room> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID home) {
        access.check(jwt, home.toString(), false);
        return db.sql("SELECT * FROM household_room WHERE household_id=? ORDER BY name")
                .param(home.toString()).query(Room.class).list();
    }

    @PatchMapping("/rooms/{id}")
    Room rename(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Rename input) {
        Room room = writable(jwt, id);
        String name = name(input.name());
        if (db.sql("UPDATE household_room SET name=? WHERE id=?").params(name, room.id()).update() == 0) {
            throw new ResponseStatusException(NOT_FOUND);
        }
        return new Room(room.id(), room.householdId(), name);
    }

    @DeleteMapping("/rooms/{id}")
    @ResponseStatus(NO_CONTENT)
    void remove(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        Room room = writable(jwt, id);
        // The composite foreign key rejects deletion while devices still reference the room.
        if (db.sql("DELETE FROM household_room WHERE id=?").param(room.id()).update() == 0) {
            throw new ResponseStatusException(NOT_FOUND);
        }
    }
}
