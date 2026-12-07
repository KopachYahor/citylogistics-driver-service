package com.kopach.logistics.driver;

import com.kopach.logistics.driver.config.InternalApiKeyFilter;
import com.kopach.logistics.driver.repository.DriverRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Старт приложения: миграции применяются, сущности совпадают со схемой (ddl-auto: validate)
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false", // Kafka для этого теста не нужна
        "internal.api-key=test-internal-key"        // ключ только для тестов
})
@AutoConfigureMockMvc
class DriverServiceApplicationTests {

    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15");

    static {
        postgres.start();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DriverRepository driverRepository;

    @Test
    void contextLoads() {
    }

    // Повтор от core после таймаута: тот же водитель, второй строки в базе нет
    @Test
    void createDriver_twiceWithSameUserId_shouldReturn201Then200() throws Exception {
        createDriver().andExpect(status().isCreated());
        Long id = driverRepository.findByUserId(10L).orElseThrow().getId();

        createDriver()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.userId").value(10));
        assertThat(driverRepository.count()).isEqualTo(1);
    }

    private ResultActions createDriver() throws Exception {
        return mockMvc.perform(post("/api/drivers")
                .header(InternalApiKeyFilter.HEADER, "test-internal-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":10,\"name\":\"Ivan\",\"phone\":\"+375291112233\"}"));
    }

    // health вне /api/**, поэтому доступен без X-Internal-Api-Key
    @Test
    void health_withoutApiKey_shouldReturnUpWithoutDetails() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }
}
