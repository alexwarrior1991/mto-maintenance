# MTO Maintenance

Spring Boot 4 / Java 25 REST API for the maintenance of railway catenary (OCS): preventive work
profile by profile, corrective work on defects, inspections with checklists, night shifts with
their daily report and the materials each job takes from the warehouse (`mto-stock`).

It is the third service of the MTO domain, next to
[`mto-configuration`](https://github.com/alexwarrior1991/mto-configuration) (infrastructure master
data) and [`mto-stock`](https://github.com/alexwarrior1991/mto-stock) (warehouse), published through
[`mto-gateway`](https://github.com/alexwarrior1991/mto-gateway) and deployed with
[`mto-platform`](https://github.com/alexwarrior1991/mto-platform). The teams, crews and vehicles of
its shifts come from `mto-resources` (people, organization and fleet).

Functional and technical documentation lives in [`docs/`](docs/README.md).

## Requirements

- JDK 25
- PostgreSQL 17 (any 16+ works; `mto-platform` runs 17)
- Docker, for the Testcontainers-backed tests and for the local environment
- RabbitMQ, Keycloak and `mto-stock`, all provided by `mto-platform`; `mto-resources` for the
  teams, crews and vehicles (without it there are no teams to give to a new order or shift, and no
  crew to start a shift with)

## Configuration

Everything is read from the environment; `.env.example` lists every variable with its default.
The ones without a default:

| Variable | What |
|---|---|
| `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | Application database |
| `KEYCLOAK_ISSUER_URI` | Realm that issues the tokens (`http://auth.mto.local:8082/realms/mto`) |
| `KEYCLOAK_CLIENT_ID`, `KEYCLOAK_AUDIENCE` | `mto-maintenance-api` |
| `KEYCLOAK_SERVICE_CLIENT_SECRET` | Secret of the service account `mto-maintenance-svc` used to call `mto-stock` |
| `KEYCLOAK_TOKEN_CONNECT_TIMEOUT`, `KEYCLOAK_TOKEN_READ_TIMEOUT` | Timeouts of the token request of that service account (`2s` / `5s`; past them the stock call fails as stock unavailable and the line is retried) |
| `KEYCLOAK_JWK_SET_CONNECT_TIMEOUT`, `KEYCLOAK_JWK_SET_READ_TIMEOUT` | Timeouts of the JWK Set download the tokens are validated with (`2s` / `3s`; Spring Security's default is 30 s + 30 s) |
| `SPRING_RABBITMQ_CONNECTION_TIMEOUT` | How long opening the connection to the broker may take (`5s`; the RabbitMQ client's default is 60 s) |
| `MTO_STOCK_URL` | Base URL of `mto-stock` (`http://localhost:8080` from the IDE) |
| `APP_REPORT_TIME_ZONE` | Zone the exported reports print in and cut their months by (`Asia/Jerusalem`); the JSON stays UTC |

Switches worth knowing: `APP_RABBITMQ_ENABLED=false` starts without a broker (no master data in,
no events out), `APP_OUTBOX_ENABLED=false` keeps writing the events and stops publishing them,
`APP_EVENTS_PREVENTIVE_DUE_SOON_ENABLED=false` switches the daily preventive check off,
`APP_STOCK_ENABLED=false` starts without `mto-stock` (material lines stay `NOT_REQUESTED`),
`APP_STOCK_SYNC_RETRY_ENABLED=false` stops retrying the material lines stock did not answer (`FAILED`)
every `APP_STOCK_SYNC_RETRY_INTERVAL` (`PT5M`), `APP_STOCK_SYNC_IMMEDIATE_RETRY=false` leaves the lines
an order transition could not settle within `APP_STOCK_SYNC_DEADLINE` (`10s`, counted from before the
order's stock project is resolved and kept below the gateway's 15 s read timeout) to that round instead
of retrying them right after commit, `APP_RABBITMQ_RESOURCES_LISTENER_ENABLED=false` stops consuming
`mto-resources` (its queue is still declared), `APP_RABBITMQ_QUEUES_TYPE=quorum` declares the two
queues it consumes and their DLQs as quorum, for a RabbitMQ cluster as on OpenShift (`classic` by
default; an existing queue has to be deleted to change type; `APP_RABBITMQ_QUEUES_DELIVERY_LIMIT`, `5`,
the unacknowledged deliveries before the DLQ), `APP_SECURITY_EXPOSE_API_DOCS=true` publishes Swagger
without a token, `APP_SHIFTS_MINIMUM_REST` (`PT12H`; `PT0S` switches it off) is the rest between two
nights of the same person, and `APP_SCOPE_ENABLED=false` stops limiting writes to the execution
packages of whoever writes.

Sizing: Tomcat, the schedulers and the listeners run on virtual threads
(`SPRING_THREADS_VIRTUAL_ENABLED`, `true`), so the limit of concurrency is the database pool,
`DATABASE_POOL_MAX_SIZE` (`10`); a request waits for a connection at most
`DATABASE_POOL_CONNECTION_TIMEOUT` (`10000` ms, below the gateway's 15 s read timeout) and then gets a 503
`APP-503`. The scheduled jobs (the outbox relay, the stock retry, the heartbeat of the background
operations, the purges) run on a pool of `SPRING_TASK_SCHEDULING_POOL_SIZE` (`4`) threads, so one that
waits does not stop the others. The inbox forgets what was applied more than `APP_INBOX_RETENTION`
(`30d`) ago and what failed more than `APP_INBOX_FAILED_RETENTION` (`90d`) ago, once a day
(`APP_INBOX_PURGE_ENABLED`, `APP_INBOX_PURGE_CRON`). `APP_OPERATIONS_MAX_ACTIVE` (`4`), the background
operations alive at once in the whole deployment, each holding a connection while it runs, is chosen
with it in view, and `APP_STOCK_SYNC_PARALLELISM` (`4`) is how many material lines of one order talk
to `mto-stock` at once.

## Spring profiles

`dev` (port 8083, SQL logging, Swagger open), `test` (used by the suite: broker and stock off,
audience validation off) and `prod` (graceful shutdown, health details hidden).

## Run locally

```bash
cd ../mto-platform && docker compose --profile stock up -d && ./keycloak/apply-partials.sh
cd ../mto-maintenance
export SPRING_PROFILES_ACTIVE=dev
export DATABASE_URL=jdbc:postgresql://localhost:5432/mto_maintenance
export DATABASE_USERNAME=mto_maintenance_user DATABASE_PASSWORD=mto_maintenance_password
export KEYCLOAK_ISSUER_URI=http://auth.mto.local:8082/realms/mto
export KEYCLOAK_TOKEN_URI=http://auth.mto.local:8082/realms/mto/protocol/openid-connect/token
export KEYCLOAK_SERVICE_CLIENT_SECRET=<Clients -> mto-maintenance-svc -> Credentials>
export SPRING_RABBITMQ_USERNAME=mto SPRING_RABBITMQ_PASSWORD=mto
./mvnw spring-boot:run
```

`auth.mto.local` must resolve to the host (`127.0.0.1 auth.mto.local` in `/etc/hosts`): the token
`iss` carries that name and the application fetches the JWK Set from it.

The whole stack, this service included, also runs from `mto-platform` with
`docker compose --profile all up -d` (published image). `compose.yaml` here builds and runs a local
image against that infrastructure:

```bash
cp .env.example .env    # fill DATABASE_*, KEYCLOAK_SERVICE_CLIENT_SECRET
docker compose up -d --build
```

## Database migrations

Flyway, `src/main/resources/db/migration`. Hibernate validates the schema on boot, so every change
is a new `V<n>__*.sql`. `V1` creates the schema, `V2` the inbox, `V3` seeds the catalogues (task
types `RG-01…RP-12`, teams A/B, inspection templates), `V4` the Envers tables; `V18` the minutes of
the task sheet; `V19` and `V20` the snapshots of `mto-resources` and the crew and vehicles of a
shift, `V21` the background operations, `V28` the inspection templates written through the API, `V29` the
indexes of the history, the shift report and the reports by date, `V31` the names of the packages, tracks
and stations and the physical order of the profiles.
Details in [`docs/03-database.md`](docs/03-database.md).

## Master data from `mto-configuration`

Profiles, disconnectors and section insulators appear as assets here without anyone creating them:
the service consumes the master-data events of `mto-configuration` through an idempotent inbox
(`mto.maintenance.master-data.queue`). A deleted track disables every asset on it. Only track
sections (`TRACK_SECTION`) are created through the API. The names of the packages, tracks and stations
come from their events too (`V31`): on a database that already had assets, republish everything once in
`mto-configuration` so that they, and the physical order of the profiles, arrive. See
[`docs/06-messaging.md`](docs/06-messaging.md).

## Teams, crews and vehicles from `mto-resources`

The people, the teams and the vehicles come from `mto-resources` through the same idempotent inbox
(`mto.maintenance.resources.queue`, bound to `mto.resources.{person,team,vehicle}.*`; this service is
deployed first, because `mto-resources` publishes with `mandatory=true`). A maintenance team of
`mto-resources` takes over the local team with the same code. Teams are no longer created or changed
here (`POST`/`PUT /teams` are 409 `TEA-001`), a local team of before takes no new orders or shifts, a
shift does not start without its crew, and a user assigned to an order is the user of a person of
`mto-resources`. A shift carries its team leader, supervisor, linemen and vehicles, copied from a
synchronized team when not given: at most 6 linemen, and a leader with 2 to 6 linemen to start;
vehicles available and towed when they do not move by themselves; nobody and no vehicle in two shifts
of one night (409 `SHF-001`). Closing says where each vehicle was left, and `mto-resources` reads it
from `shift.closed`. See [`docs/02-domain-model.md`](docs/02-domain-model.md) and
[`docs/06-messaging.md`](docs/06-messaging.md).

## Events for `mto-notification`

What happens here that deserves a notice — an order created or moved on, a defect opened or
resolved, an inspection with a failed item, a shift started, closed or cancelled (also read by
`mto-resources`, to move its vehicles), a material line the warehouse rejected or did not answer,
an asset disabled here, the preventives about to fall due — is published as an event on the
service's own exchange, `mto.maintenance.exchange` (`mto.maintenance.<entity>.<event>`), with who
did it and under which `X-Correlation-Id`. The event is written in the same transaction as the change, into an outbox (`outbox_message`), and a
relay publishes it afterwards waiting for the broker's confirmation, so nothing is announced that
did not happen and nothing is lost while RabbitMQ is down. `GET/POST /actuator/outbox` shows and
redrives what is stuck. The contract and one JSON example per event are in
[`docs/06-messaging.md`](docs/06-messaging.md) and `docs/messaging/examples/`.

## Materials and `mto-stock`

A material line references a material and a warehouse of `mto-stock` by id. Planning an order
reserves every line, completing it consumes the reservations (or registers a direct output when
the order has no stock project), cancelling takes out what each line already used and releases the
rest. The call goes out with the service
account `mto-maintenance-svc`, which needs `stock-read` and `stock-write` on `mto-stock-api`
(`mto-platform/keycloak/apply-partials.sh` grants them locally). When `mto-stock` is down the line
is left `FAILED`; when it answers no (not enough stock, a warehouse retired...) it is left `REJECTED`
with the reason. `POST /orders/{id}/materials/{usageId}/sync` retries, and before consuming or
releasing it asks `mto-stock` how the reservation is, so repeating never consumes twice
([`docs/02-domain-model.md`](docs/02-domain-model.md)). An order transition talks to `mto-stock` for
all its lines at once, under one deadline: a line that does not answer in time is left `FAILED`, the
order goes on, and the line is retried right after the commit.

## Security

Keycloak resource server, audience `mto-maintenance-api`. Permissions are client roles, profiles are
realm composites (`mto-maintenance-viewer`, `-technician`, `-manager`), and the three also carry
`config-read`, `stock-read` and `resources-read` so a screen can name the tracks, stations, materials,
warehouses and parking sites this service only stores as ids, and pick the crew and vehicles of a
shift among the people and the fleet of `mto-resources`; see [`keycloak/README.md`](keycloak/README.md).

| Verb / action | Permission |
|---|---|
| `GET` | `maintenance-read` |
| `POST`, `PUT` | `maintenance-write` |
| `DELETE /assets/{id}`, `PUT /assets/{id}` with `enabled=false`, `DELETE /orders/{id}/materials/{usageId}` | `maintenance-delete` |
| `cancel` of an order, `complete` of an order with `force`, `resolve`/`close`/`discard` of a defect | `maintenance-supervise` (on top of `maintenance-write`) |
| `/actuator/**` (except health/info) | `ops-metrics` / `ops-write` |

No CORS of its own: every browser comes in through `mto-gateway`, which handles CORS and strips
`Origin` before calling this service. There is no `.cors()` and no open `OPTIONS` here, so a preflight
that reached the service directly needs a token like any other request (`ApiAuthorizationRulesTest`).

```bash
TOKEN=$(curl -s -X POST http://auth.mto.local:8082/realms/mto/protocol/openid-connect/token \
  -d grant_type=password -d client_id=mto-frontend \
  -d username=mantenimiento.tecnico -d password=local | jq -r .access_token)
curl -s http://localhost:8083/api/v1/maintenance/orders -H "Authorization: Bearer $TOKEN"
```

## API documentation

Swagger UI at `/swagger-ui.html`, OpenAPI at `/v3/api-docs` (open in `dev`, behind
`APP_SECURITY_EXPOSE_API_DOCS` elsewhere). The resources and the transition rules are summarised in
[`docs/04-rest-api.md`](docs/04-rest-api.md); `http/maintenance-api.http` walks through a complete
preventive shift. `POST /orders/{id}/tasks/generate` with `Prefer: respond-async` answers 202 with a
background operation when it does not finish within its wait (`GET /operations/{id}`, shown to whoever
asked for it, `maintenance-supervise` or `ops-write`), or 429 `OPS-429` with `Retry-After` when too
many are running.

## Actuator and tracing

`/actuator/health` and `/actuator/info` are public; `metrics`, `prometheus` and `outbox` (the state
of the outbox) need `ops-metrics`, and `POST /actuator/outbox` (redrive of the `FAILED` events)
`ops-write`.
Traces go to the OTLP collector of `mto-platform` (`OTEL_EXPORTER_OTLP_TRACES_ENDPOINT`), including
the trace that arrives in the RabbitMQ headers.

## Running tests

```bash
./mvnw test                     # Testcontainers: postgres:17-alpine
./mvnw verify                   # + KeycloakAuthorizationIT (skipped without Docker)
```

Without Docker, point the suite at any PostgreSQL:

```bash
TEST_DATABASE_URL=jdbc:postgresql://localhost:5432/mto_maintenance_test \
TEST_DATABASE_USERNAME=mto_maintenance TEST_DATABASE_PASSWORD=mto_maintenance ./mvnw test
```
