# 01 · Architecture

## Stack

Java 25, Spring Boot 4.2, Spring Data JPA + Hibernate Envers, Flyway, PostgreSQL, MapStruct,
Lombok, Spring AMQP, Spring Security (OAuth2 resource server + OAuth2 client for the outgoing
service account), Spring `RestClient` + Spring Cloud CircuitBreaker (Resilience4j), springdoc,
Micrometer/OpenTelemetry, Testcontainers.

## Layers

```
com.alejandro.mtomaintenance
├── domain.model            state machines, kp ranges, quantities, workload estimate (no Spring, no JPA)
├── application
│   ├── dto.<resource>      request/response records with Bean Validation
│   ├── dto.export          format-neutral report document + ReportFormat (not API types, like dto.messaging)
│   ├── service             public interfaces (one per resource + StockClient, StatusHistoryService,
│   │                       MaintenanceCodeGenerator, WorkloadEstimator, ReportExportService, ...)
│   ├── service.impl        package-private implementations and shared helpers
│   ├── mapper              MapStruct, entity -> response only
│   └── exception           business exceptions mapped by GlobalExceptionHandler
├── infrastructure
│   ├── persistence.entity | .repository | .specification | .audit
│   ├── web.controller | web.exception
│   ├── messaging.rabbitmq  consumers of the master-data and resources channels; names of the own exchange
│   ├── messaging.outbox    the outbox that publishes the own events (copy of mto-configuration's)
│   ├── export              XlsxReportExporter (POI) and PdfReportExporter (OpenPDF)
│   └── stock               RestClientStockClient
└── configuration           security, rabbitmq, messaging signature, outbox, events (the daily preventive check), async (the
                            virtual-thread executor and the background operations), stock client and stock sync, JPA auditing, OpenAPI
```

Rules that keep the layers honest:

- Controllers talk to service interfaces and return DTOs; entities never cross the API boundary.
- Services build entities with their Lombok builders and validate invariants through the domain
  package; `DomainGuard.domain(...)` converts an `IllegalArgumentException` into a 400.
- Repositories with native SQL (`upsertFromMasterData`, `deactivateFromMasterData`,
  `deactivateByTrack`, the `upsertFromResources` of people, vehicles and teams, the inbox, the
  background operations) are the only place where a watermark, an idempotency key or a cap is
  checked, and always inside the writing statement.
- Every state change of an order or a defect goes through `StatusHistoryService`, which records
  who changed what and why.
- The reports are exported by turning them into one `ReportDocument` and handing it to the
  `ReportExporter` of the requested format. The exporters are `@Component`s indexed by format at
  startup, the same registry-by-key the master-data handlers use, so a new format is one class and
  one enum constant: the controllers only choose between the DTO and a file. A document may carry figures
  (`ReportFigure`, sealed: tiles, donut, bars, track ribbons, track diagram), described without a format too:
  the PDF draws them (`PdfFigureWriter`, `PdfChartPainter`, `PdfTrackPainter`) and the workbook makes native
  charts and painted cells of them (`XlsxFigureWriter`, `XlsxChartWriter`, `XlsxTrackWriter`).

## Integrations

| Direction | Peer | Mechanism |
|---|---|---|
| Inbound | `mto-configuration` | RabbitMQ master-data events → inbox → asset upserts |
| Inbound | `mto-resources` | RabbitMQ person, team and vehicle events → inbox → snapshot upserts |
| Outbound | `mto-notification`, `mto-resources` | Own events through the outbox (`mto.maintenance.exchange`); `mto-resources` reads the shifts |
| Outbound | `mto-stock` | REST, service account `mto-maintenance-svc`, circuit breaker `stock` |
| Inbound | `mto-gateway` / browser | JWT of the `mto` realm with audience `mto-maintenance-api` |

## Cross-cutting

- **Security**: `SecurityConfiguration` maps verbs to `maintenance-*` roles under
  `/api/v1/maintenance/**`; `@PreAuthorize` adds `maintenance-supervise` on the supervision actions.
- **Errors**: `GlobalExceptionHandler` → `ApiErrorResponse` with a stable `errorCode`
  (`BusinessErrorCodeResolver`): `ORD-404`, `TRN-001`, `AST-001`, `MAT-001`, `INS-001`, `SHF-001`,
  `TEA-001`, `STK-001`, `STK-422`, `STK-503`, `OPS-429`, `VAL-001`, `REQ-VALIDATION`, `AUTH-401/403`.
  A background operation that fails stores the same status and code (`ApiOperationErrorTranslator`).
- **Pagination**: `PageResponse<T>` with `PageMetadataResponse`.
- **Observability**: Actuator health/info public; metrics and prometheus behind `ops-metrics`;
  traces exported by OTLP, including the trace propagated in the RabbitMQ headers.
- **Threads**: virtual threads (`spring.threads.virtual.enabled`, `SPRING_THREADS_VIRTUAL_ENABLED`,
  `true` by default) for Tomcat's requests (`tomcat-handler-N`), the `@Scheduled` jobs (`SchedulingConfiguration`,
  `scheduling-N`: a pool of `spring.task.scheduling.pool.size`, `SPRING_TASK_SCHEDULING_POOL_SIZE`, 4,
  virtual or platform threads by the same flag, so no job waits for another. Boot's own scheduler runs
  every fixed-delay job on one thread, with virtual threads and without: the outbox relay waiting for the
  broker's confirms, or the stock retry waiting for `mto-stock`, stopped the heartbeat of the background
  operations, which another replica then declared abandoned while they were still working. A job still
  never overlaps itself), the RabbitMQ consumer (`rabbit-simple-N`) and the
  `stock` circuit breaker (`StockCircuitBreakerExecutorConfiguration`, `stock-circuit-N`: Spring Cloud
  CircuitBreaker runs each call on its own executor, a platform pool the flag does not reach). The
  `outbox-dispatch` thread stays a single platform thread on purpose: `OutboxDispatchTrigger`
  coalesces wake-ups on it. A single request is no faster; what changes is how many can wait at once
  without an OS thread each. The limit is the connection pool (`DATABASE_POOL_MAX_SIZE`, 10 by
  default), and the pools of every service share the `max_connections` (100) of the PostgreSQL of
  `mto-platform`. A request waits for a connection at most `spring.datasource.hikari.connection-timeout`
  (`DATABASE_POOL_CONNECTION_TIMEOUT`, in ms: 10000 instead of Hikari's 30 s, below the gateway's 15 s read
  timeout): past it, 503 `APP-503`, instead of waiting, and committing, after the gateway has answered
  504. A connection is held while a stock call runs inside an order transition, and by
  every background operation while it runs (`app.operations.max-active`, 4, is chosen with the pool in
  view). The background work itself runs on `AsyncConfiguration`'s executor, a virtual thread per task
  with the caller's `SecurityContext` and MDC, and so do the material lines of one order transition.
- **Deadlines of what waits for others**: nothing waits without a limit, and no request waits longer
  than the gateway (15 s).

  | Wait | Limit | Property (variable) |
  |---|---|---|
  | The JWK Set the JWTs are validated with (lazy, cached by Spring Security) | connect 2 s, read 3 s (Spring Security's default is 30 s + 30 s) | `app.keycloak.http.jwk-set-connect-timeout`, `jwk-set-read-timeout` (`KEYCLOAK_JWK_SET_*`) |
  | The token of `mto-maintenance-svc` (`client_credentials`) | connect 2 s, the whole answer 5 s (Spring Security's default client has **no** timeout) | `app.keycloak.http.token-connect-timeout`, `token-read-timeout` (`KEYCLOAK_TOKEN_*`) |
  | Each call to `mto-stock` | connect 2 s, read 10 s, and 10 s for the whole call in the circuit `stock` (its token included) | `spring.http.clients.*` (`APP_STOCK_CONNECT_TIMEOUT`, `APP_STOCK_READ_TIMEOUT`), `app.stock.circuit-breaker.timeout` (`APP_STOCK_CB_TIMEOUT`) |
  | All the material lines of one order transition | 10 s | `app.stock.sync.deadline` (`APP_STOCK_SYNC_DEADLINE`) |
  | A connection of the pool | 10 s, then 503 `APP-503` | `spring.datasource.hikari.connection-timeout` (`DATABASE_POOL_CONNECTION_TIMEOUT`) |
  | Opening the connection to RabbitMQ | 5 s (the RabbitMQ client's default is 60 s; its AMQP handshake with a broker that accepts and does not answer is cut at 10 s by the client itself) | `spring.rabbitmq.connection-timeout` (`SPRING_RABBITMQ_CONNECTION_TIMEOUT`) |

  `KeycloakHttpClients` (`configuration/security`, the same class as in `mto-resources`) builds the
  first two as Spring Security builds its defaults (the same message converters and OAuth2 error
  handler for the token, the same `RestTemplate` for the JWK Set) with the timeouts of
  `KeycloakHttpProperties` added; one that is zero stops the startup. Until then a Keycloak that
  accepted the token request and never answered was only cut by the circuit's 10 s, the deadline of a
  whole transition, and was reported as stock not answering. A token request past its timeout is an
  `OAuth2AuthorizationException`, which `RestClientStockClient` turns into `StockUnavailableException`
  like any other outage: the line is left `FAILED`, retried, and the failure counts for the circuit
  (without a token no call reaches stock either). A JWK Set that cannot be downloaded is a 401 for
  that request, as before, only sooner: Spring Security's `withJwkSetUri` builder does not expose
  Nimbus's outage tolerance, so there is none. The circuit `stock` has no slow-call threshold on
  purpose: a call slower than its 10 s is already a failure, and below that `mto-stock` is slow by
  design when outputs of one material queue on its row lock, which must not open the circuit.

  No global `lock_timeout`, on purpose: the waits on locks here are part of the rules (the advisory
  locks that queue the generations of a package and the shifts of a person or a vehicle, the row a
  background operation's turn is decided on), and a global timeout would turn a write that queued
  behind another into an error the client has to repeat. What bounds a request is the connection
  timeout above, `Prefer: respond-async` for what may take long, and the gateway.
