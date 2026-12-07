package com.kopach.logistics.driver.controller;

import com.kopach.logistics.driver.dto.CreateDriverRequest;
import com.kopach.logistics.driver.dto.DriverResponse;
import com.kopach.logistics.driver.entity.Driver;
import com.kopach.logistics.driver.entity.DriverStatus;
import com.kopach.logistics.driver.repository.DriverRepository;
import jakarta.validation.Valid;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/drivers")
public class DriverController {

    private final DriverRepository driverRepository;

    public DriverController(DriverRepository driverRepository) {
        this.driverRepository = driverRepository;
    }

    @GetMapping
    public List<DriverResponse> getAll() {
        return driverRepository.findAll().stream()
                .map(DriverResponse::from)
                .toList();
    }

    @GetMapping("/available")
    public List<DriverResponse> getAvailable() {
        return driverRepository.findAllByStatus(DriverStatus.AVAILABLE).stream()
                .map(DriverResponse::from)
                .toList();
    }

    @GetMapping("/{id}")
    public ResponseEntity<DriverResponse> getById(@PathVariable Long id) {
        return driverRepository.findById(id)
                .map(DriverResponse::from)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    // Идемпотентно по userId: core повторяет запрос, если не дождался ответа.
    // Новый водитель — 201, уже созданный — 200 с ним же, второй не появится
    @PostMapping
    public ResponseEntity<DriverResponse> create(@RequestBody @Valid CreateDriverRequest request) {
        Optional<Driver> existing = driverRepository.findByUserId(request.getUserId());
        if (existing.isPresent()) {
            return ResponseEntity.ok(DriverResponse.from(existing.get()));
        }

        Driver driver = new Driver(
                request.getUserId(),
                request.getName(),
                request.getPhone(),
                DriverStatus.AVAILABLE
        );
        try {
            Driver saved = driverRepository.save(driver);
            return ResponseEntity.status(HttpStatus.CREATED).body(DriverResponse.from(saved));
        } catch (DataIntegrityViolationException e) {
            // Гонка: первый запрос ещё выполнялся, когда пришёл повтор, и оба не нашли водителя.
            // Второго остановил уникальный индекс: возвращаем того, кто успел сохраниться.
            // Если водителя всё равно нет, причина другая — отдаём исходную ошибку
            Driver winner = driverRepository.findByUserId(request.getUserId()).orElseThrow(() -> e);
            return ResponseEntity.ok(DriverResponse.from(winner));
        }
    }
}