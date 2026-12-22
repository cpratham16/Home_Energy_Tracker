package com.pratham.user_service.integration;

import com.pratham.user_service.dto.UserDto;
import com.pratham.user_service.entity.User;
import com.pratham.user_service.repository.UserRepository;
import com.pratham.user_service.testsupport.MySqlTestcontainersBase;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.http.HttpHeaders;
import com.pratham.user_service.controller.HouseholdController.Home;
import com.pratham.user_service.controller.HouseholdController.Create;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@AutoConfigureTestRestTemplate
@ActiveProfiles("test")
public class UserServiceIntegrationTest extends MySqlTestcontainersBase {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;

    @Test
    void createUser_viaRestApi_persistsAndReturnsUser() {
        UserDto request = UserDto.builder()
                .name("Leet")
                .surname("Journey")
                .email("pratham@gmail.com")
                .address("123 Coding St")
                .alerting(true)
                .energyAlertingThreshold(2000.0)
                .build();

        ResponseEntity<UserDto> response =
                restTemplate.postForEntity("/api/v1/user", request, UserDto.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getId()).isNotNull();
        assertThat(response.getBody().getName()).isEqualTo("Leet");
        assertThat(response.getBody().getSurname()).isEqualTo("Journey");
        assertThat(response.getBody().getAddress()).isEqualTo("123 Coding St");
        assertThat(response.getBody().getEmail()).isEqualTo("pratham@gmail.com");
        assertThat(response.getBody().isAlerting()).isTrue();
        assertThat(response.getBody().getEnergyAlertingThreshold()).isEqualTo(2000.0);

        ResponseEntity<UserDto> loaded =
                restTemplate.getForEntity("/api/v1/user/"
                        + response.getBody().getId(), UserDto.class);

        assertThat(loaded.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loaded.getBody()).isNotNull();
        assertThat(loaded.getBody().getEmail()).isEqualTo("pratham@gmail.com");
    }

    @Test
    void saveUser_viaRepository_roundTripsThroughMysql() {
        User saved = userRepository.save(User.builder()
                .name("Grace")
                .surname("Hopper")
                .email("grace.it@example.com")
                .address("2 Compiler Way")
                .alerting(false)
                .energyAlertingThreshold(900.0)
                .build());

        assertThat(saved.getId()).isNotNull();

        User fromDb = userRepository.findById(saved.getId()).orElseThrow();
        assertThat(fromDb.getEmail()).isEqualTo("grace.it@example.com");
        assertThat(fromDb.getName()).isEqualTo("Grace");
        assertThat(fromDb.isAlerting()).isFalse();
        assertThat(fromDb.getEnergyAlertingThreshold()).isEqualTo(900.0);
    }


    @Test
    void updateUser_viaRestApi_persistsChanges() {
        UserDto createRequest = UserDto.builder()
                .name("Alan")
                .surname("Turing")
                .email("alan.update.it@example.com")
                .address("10 Bletchley Park")
                .alerting(true)
                .energyAlertingThreshold(500.0)
                .build();

        ResponseEntity<UserDto> created =
                restTemplate.postForEntity("/api/v1/user", createRequest, UserDto.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        Long id = created.getBody().getId();

        UserDto updateRequest = UserDto.builder()
                .id(id)
                .name("Alan Mathison")
                .surname("Turing")
                .email("alan.update.it@example.com")
                .address("12 Wilmslow Rd")
                .alerting(false)
                .energyAlertingThreshold(750.0)
                .build();

        ResponseEntity<String> updateResponse = restTemplate.exchange(
                "/api/v1/user/" + id,
                HttpMethod.PUT,
                new HttpEntity<>(updateRequest),
                String.class);

        assertThat(updateResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updateResponse.getBody()).isEqualTo("User updated successfully");

        ResponseEntity<UserDto> loaded =
                restTemplate.getForEntity("/api/v1/user/" + id, UserDto.class);
        assertThat(loaded.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loaded.getBody()).isNotNull();
        assertThat(loaded.getBody().getName()).isEqualTo("Alan Mathison");
        assertThat(loaded.getBody().getAddress()).isEqualTo("12 Wilmslow Rd");
        assertThat(loaded.getBody().isAlerting()).isFalse();
        assertThat(loaded.getBody().getEnergyAlertingThreshold()).isEqualTo(750.0);
    }

    @Test
    void deleteUser_viaRestApi_removesUser() {
        UserDto createRequest = UserDto.builder()
                .name("Edsger")
                .surname("Dijkstra")
                .email("edsger.delete.it@example.com")
                .address("3 Structured Programming Ln")
                .alerting(false)
                .energyAlertingThreshold(300.0)
                .build();

        ResponseEntity<UserDto> created =
                restTemplate.postForEntity("/api/v1/user", createRequest, UserDto.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        Long id = created.getBody().getId();

        ResponseEntity<Void> deleteResponse = restTemplate.exchange(
                "/api/v1/user/" + id,
                HttpMethod.DELETE,
                HttpEntity.EMPTY,
                Void.class);

        assertThat(deleteResponse.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<UserDto> afterDelete =
                restTemplate.getForEntity("/api/v1/user/" + id, UserDto.class);
        assertThat(afterDelete.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }


    @MockitoBean
    JwtDecoder decoder;

    private HttpHeaders asUser(String subject) {
        when(decoder.decode(subject)).thenReturn(Jwt.withTokenValue(subject)
                .header("alg", "RS256").subject(subject).build());
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(subject);
        return headers;
    }

    @Test
    void householdAccessIsLimitedToActiveMembers() {
        String path = "/api/v1/households";
        assertThat(restTemplate.getForEntity(path, String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        HttpHeaders owner = asUser("owner");
        HttpHeaders other = asUser("other");
        assertThat(restTemplate.postForEntity(path, new HttpEntity<>(new Create(" "), owner),
                String.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        var created = restTemplate.postForEntity(path, new HttpEntity<>(new Create(" My home "), owner), Home.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Home home = created.getBody();
        assertThat(home.name()).isEqualTo("My home");
        assertThat(home.role()).isEqualTo("OWNER");
        String detail = path + "/" + home.id();
        assertThat(restTemplate.exchange(detail, HttpMethod.GET, new HttpEntity<>(owner), Home.class)
                .getBody()).isEqualTo(home);
        assertThat(restTemplate.exchange(detail, HttpMethod.GET, new HttpEntity<>(other), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.exchange(path, HttpMethod.GET, new HttpEntity<>(other), Home[].class)
                .getBody()).isEmpty();
    }
}
