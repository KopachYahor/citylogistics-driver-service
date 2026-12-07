# CityLogistics — Driver Service

Сервис водителей проекта CityLogistics: хранит водителей, назначает свободного водителя
на новый заказ и освобождает его, когда заказ доставлен или отменён.

Общее описание проекта, схема и полная инструкция запуска — в README
[citylogistics-core](https://github.com/KopachYahor/citylogistics-core). Инфраструктура (Kafka, обе базы) поднимается
оттуда же.

## Роль в системе

| Как общается | Что происходит |
|---|---|
| Kafka: читает `order.created` | Находит водителя `AVAILABLE`, создаёт запись в `order_assignments`, ставит водителю `BUSY`, публикует `driver.assigned` |
| Kafka: читает `order.status-changed` | При `DELIVERED` или `CANCELLED` снова делает водителя `AVAILABLE` |
| REST: `POST /api/drivers` | core вызывает его при регистрации пользователя с ролью `DRIVER` |

Группа консьюмеров: `driver-service-group`. Ключ сообщений — id заказа.

## Стек

Java 21, Spring Boot 3.3, Spring Kafka (`@KafkaListener`), Spring Data JPA, PostgreSQL 15,
Flyway (V1–V3), JUnit 5, Mockito, Testcontainers. Своя база `drivers` на порту 5433
(Database per Service).

## REST API

| Метод и адрес | Что делает |
|---|---|
| `GET /api/drivers` | Все водители |
| `GET /api/drivers/available` | Свободные водители |
| `GET /api/drivers/{id}` | Водитель по id |
| `POST /api/drivers` | Создать водителя: `userId`, `name`, `phone`. Новый — `201`, с таким `userId` уже есть — `200` с ним же |

Каждый запрос должен нести заголовок `X-Internal-Api-Key` с общим ключом
(`InternalApiKeyFilter`), иначе ответ `401 {"error":"Unauthorized"}`. Ключ задаётся
переменной окружения `INTERNAL_API_KEY`, одинаковой у core и driver-service. Пример:

```
curl localhost:8082/api/drivers -H "X-Internal-Api-Key: <общий_ключ>"
```

Без ключа доступен только `GET /actuator/health` (Spring Boot Actuator): `{"status":"UP"}`,
если сервис и его БД работают, иначе `DOWN` и код 503. Остальные эндпоинты Actuator наружу не открыты.

## Ключевые решения

- **Идемпотентное создание водителя.** core повторяет `POST /api/drivers`, если не дождался ответа.
  Поэтому сервис сначала ищет водителя по `userId` и возвращает его. Если первый запрос и повтор
  выполняются одновременно, второго остановит уникальный индекс `idx_drivers_user_id`, и сервис
  вернёт того, кто успел сохраниться.
- **Идемпотентность назначения.** Kafka доставляет «хотя бы один раз», а core повторяет
  `order.created` для заказов, которые долго в `NEW`. Поэтому `OrderCreatedListener` сначала ищет
  назначение заказа (`findByOrderId`). Повтор события не создаёт второе назначение, а уже
  сделанное отправляет ещё раз: так core получит `driver.assigned`, даже если первое событие
  потерялось. core обрабатывает повтор идемпотентно. У топика одна партиция, поэтому в группе его читает только один
  экземпляр сервиса. Но при перебалансировке (экземпляр завис или перезапустился)
  то же сообщение может обрабатываться повторно, пока первая обработка ещё не закончилась.
  На этот случай стоит `UNIQUE` на `order_assignments.order_id` (миграция V3): вторая
  вставка не пройдёт, транзакция откатится, а при повторной попытке сработает проверка.
- **Освобождается только текущий заказ водителя.** `OrderStatusChangedListener` сверяет
  заказ из события с последним назначением водителя. Старое повторное событие не освободит
  водителя, который уже везёт другой заказ.
- **Транзакции.** Изменения в слушателях обёрнуты в `@Transactional`: назначение
  и смена статуса водителя сохраняются вместе или не сохраняются вовсе.
- **Событие — только после коммита.** `DriverAssignedPublisher` отправляет `driver.assigned`
  после коммита транзакции: если она откатится, core не получит назначение, которого нет.
- **Свободный водитель выбирается с блокировкой.** `findFirstByStatus` читает водителя через
  `SELECT ... FOR UPDATE`: два экземпляра сервиса не назначат одного водителя на два заказа.
- **Битые сообщения не блокируют чтение.** `ErrorHandlingDeserializer` логирует и
  пропускает сообщение, которое не разбирается как JSON.
- **`auto-offset-reset: earliest`.** При самом первом запуске сервис прочитает и заказы,
  созданные до его старта.

## Запуск

**Весь проект в Docker.** Сервис собирается своим `Dockerfile` (двухэтапная сборка: Maven → JRE,
запуск не от root) и запускается из `docker-compose.yml` репозитория core вместе с базами и Kafka.
Этот репозиторий должен лежать рядом с core. Инструкция — в README core, раздел «Запуск с нуля»:
`cd ../citylogistics-core && docker compose up -d --build`. В этом случае `.env` здесь не нужен:
ключ берётся из `.env` core.

**Из IDE (для разработки):**

1. Поднять только инфраструктуру из core:
   `cd ../citylogistics-core && docker compose up -d postgres postgres-drivers kafka kafka-ui`.
2. Скопировать `.env.example` в `.env` и вписать `INTERNAL_API_KEY` — тот же, что в `.env` core
   (Spring читает `.env` сам; можно и переменной окружения). Как сгенерировать ключ — в README core.
3. Запустить сервис (порт 8082):
   ```
   .\mvnw.cmd spring-boot:run
   ```
   На macOS/Linux: `./mvnw spring-boot:run`. Или из IntelliJ: `DriverServiceApplication`.

Порядок запуска core и driver-service не важен: события подождут в Kafka. Но для
регистрации водителя driver-service должен уже работать.

## Тесты

```
.\mvnw.cmd test
```

Нужен запущенный Docker. Тест запуска приложения поднимает временную PostgreSQL
(Testcontainers) и проверяет миграции и соответствие сущностей схеме. Слушатели Kafka
покрыты unit-тестами на Mockito (`OrderCreatedListenerTest`, `OrderStatusChangedListenerTest`),
защита REST и создание водителя — тестами на MockMvc (`DriverControllerApiKeyTest`,
`DriverControllerCreateTest`).
Рабочая база на 5433 не используется, `INTERNAL_API_KEY` для тестов не нужен.

## Известные ограничения

1. **Защита REST простая.** Один общий ключ без срока жизни и ролей; при утечке его
   нужно сменить вручную в обоих сервисах. В продакшене обычно используют токены
   сервисов (OAuth2 client credentials) или mTLS.
2. **Повтор назначения — на стороне core.** Если свободного водителя нет, сервис только пишет
   в лог; заказ получит водителя, когда core повторит `order.created` (раз в 30 секунд).
3. **Двойная запись.** Если Kafka недоступна сразу после коммита, `driver.assigned` теряется
   (ошибка видна в логе). Его восстанавливает повтор `order.created` от core, полного
   решения (Outbox) нет.
4. **DTO событий продублированы.** `OrderCreatedEvent` и `OrderStatusChangedEvent` лежат
   в пакете `com.kopach.logistics.order.dto`, как в core: `JsonSerializer` передаёт полное
   имя класса в заголовке `__TypeId__`, и оно должно совпадать в обоих сервисах.
