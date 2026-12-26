package com.pratham.device_service;

import com.pratham.device_service.entity.Device;
import com.pratham.device_service.model.DeviceType;
import com.pratham.device_service.repository.DeviceRepository;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
@Slf4j
@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
class DeviceServiceApplicationTests {
    @Container
    @ServiceConnection
    static final MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    public static final int NUMBER_OF_DEVICES = 200;
    public static final int USERS = 10;
    @Autowired
    private DeviceRepository deviceRepository;

	@Test
	void contextLoads() {
	}

    @Disabled
    @Test
    void createDevices() {
        for (int i = 1; i <= NUMBER_OF_DEVICES; i++) {
            var device = Device.builder()
                    .name("Device" + i)
                    .type(DeviceType.values()[i % DeviceType.values().length])
                    .location("Location" + ((i % 3) + 1))
                    .userId((long) ((i % USERS) + 1))
                    .build();
            deviceRepository.save(device);
        }
        log.info("Device Repository has been populated");
    }

}
