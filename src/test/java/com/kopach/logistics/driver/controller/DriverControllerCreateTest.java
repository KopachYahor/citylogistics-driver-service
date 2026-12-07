package com.kopach.logistics.driver.controller;

import com.kopach.logistics.driver.config.InternalApiKeyFilter;
import com.kopach.logistics.driver.entity.Driver;
import com.kopach.logistics.driver.entity.DriverStatus;
import com.kopach.logistics.driver.repository.DriverRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Обычный повтор проверен на настоящей базе в DriverServiceApplicationTests.
// Гонку двух запросов на ней поймать трудно, поэтому здесь её разыгрывает мок
@WebMvcTest(DriverController.class)
@TestPropertySource(properties = "internal.api-key=test-internal-key")
class DriverControllerCreateTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DriverRepository driverRepository;

    @Test
    void concurrentRepeat_stoppedByUniqueIndex_shouldReturnSavedDriver() throws Exception {
        Driver winner = new Driver(10L, "Ivan", "+375291112233", DriverStatus.AVAILABLE);
        // При проверке водителя ещё нет, а после отказа уникального индекса он уже сохранён
        when(driverRepository.findByUserId(10L)).thenReturn(Optional.empty(), Optional.of(winner));
        when(driverRepository.save(any())).thenThrow(new DataIntegrityViolationException("idx_drivers_user_id"));

        mockMvc.perform(post("/api/drivers")
                        .header(InternalApiKeyFilter.HEADER, "test-internal-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":10,\"name\":\"Ivan\",\"phone\":\"+375291112233\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(10));
    }
}
