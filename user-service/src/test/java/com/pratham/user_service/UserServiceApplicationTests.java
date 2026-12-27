package com.pratham.user_service;

import com.pratham.user_service.entity.User;
import com.pratham.user_service.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@Transactional
class UserServiceApplicationTests {
    @Container
    @ServiceConnection
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Autowired
    private UserRepository users;

    @Test
    void freshSchemaHasNoSampleUsers() {
        assertThat(users.count()).isZero();
    }

    @Test
    void persistsDistinctAlertPreferences() {
        for (int i = 1; i <= 10; i++) {
            users.save(User.builder()
                    .name("User" + i)
                    .email("user" + i + "@example.test")
                    .alerting(i % 2 == 0)
                    .energyAlertingThreshold(1000.0 + i)
                    .build());
        }
        users.flush();
        assertThat(users.findAll()).hasSize(10)
                .filteredOn(User::isAlerting)
                .extracting(User::getEnergyAlertingThreshold)
                .containsExactlyInAnyOrder(1002.0, 1004.0, 1006.0, 1008.0, 1010.0);
    }
}
