package com.pratham.device_service;

import com.pratham.device_service.entity.Device;
import com.pratham.device_service.model.DeviceType;
import com.pratham.device_service.repository.DeviceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
class DeviceServiceApplicationTests {
    @Container
    @ServiceConnection
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Autowired
    private DeviceRepository devices;

    @Test
    void contextLoads() {
        assertThat(devices).isNotNull();
    }

    // User owns these two legacy tables in the shared database. Apply its actual migrations.
    @Test
    @Transactional
    @Sql(scripts = {
            "file:../user-service/src/main/resources/db/migration/V1__user_table.sql",
            "file:../user-service/src/main/resources/db/migration/V2__device_table.sql"
    }, statements = "INSERT INTO `user` (id,name,email) VALUES (1,'One','one@example.test'),(2,'Two','two@example.test')")
    void deviceQueriesAreScopedToTheRequestedUser() {
        devices.save(Device.builder().name("Light").type(DeviceType.LIGHT).userId(1L).build());
        devices.save(Device.builder().name("Camera").type(DeviceType.CAMERA).userId(2L).build());
        devices.flush();
        assertThat(devices.findAllByUserId(1L)).extracting(Device::getName).containsExactly("Light");
        assertThat(devices.findAllByUserId(2L)).extracting(Device::getName).containsExactly("Camera");
        assertThat(devices.findAllByUserId(3L)).isEmpty();
    }
}
