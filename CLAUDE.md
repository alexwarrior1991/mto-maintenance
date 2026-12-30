# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project

MTO Maintenance: a Spring Boot 4 / Java 25 API for the maintenance of railway catenary (overhead
contact system). It plans and records **preventive** maintenance profile by profile (a profile is a
pole with its cantilever and wires), **corrective** work on defects, **inspections** with checklists,
night **shifts** with their daily report and the **materials** each job consumes, reserved and
consumed in the sibling warehouse service `mto-stock`.

Read `docs/` in order for the full domain and architecture context: `00-project-overview.md`,
`01-architecture.md`, `02-domain-model.md`, `03-database.md`, `04-rest-api.md`,
`05-development-roadmap.md`, `06-messaging.md`, `07-auditing.md`. Those documents plus this file are
the source of truth; `03-database.md` documents the schema and should be checked before changing
persistence code.

⚠️ `mto-stock`, `mto-configuration` and `mto-resources` are **independent sibling repositories**, not
modules of this one. Infrastructure master data (stations, tracks, profiles, disconnectors, section
insulators) belongs to `mto-configuration` and arrives here as events; the materials catalogue and the
stock belong to `mto-stock` and are reached through its REST API; the people, the organization and
the fleet belong to `mto-resources` and arrive here as events. **Nothing of them is re-modelled
here**: `catenary_asset` keeps only the snapshot a maintenance job needs (code, kp, track, station,
sectioning), `crew_person`/`fleet_vehicle`/`maintenance_instrument`/a synchronized `maintenance_team`
only what a shift needs (with the qualifications, documents and calibration dates its expiry rules
read, `V23`, and when each person and vehicle is not available and the capabilities of each model,
`V24`), and every material line stores the `mto-stock` ids.

⚠️ The local infrastructure (PostgreSQL, RabbitMQ, Keycloak, the trace collector, and `mto-stock`
itself) is brought up by `mto-platform`. `compose.yaml` here holds **only the application**.

## Commands

```bash
./mvnw compile
./mvnw test                                          # full suite (Docker for Testcontainers, or TEST_DATABASE_* pointing at a PostgreSQL)
./mvnw test -Dtest=BusinessLayerTest                  # one class
./mvnw test -Dtest=BusinessLayerTest#planningReservesEveryMaterialInStock
./mvnw spring-boot:run                               # SPRING_PROFILES_ACTIVE=dev + DATABASE_* (see README)
```

Local environment:

```bash
cd ../mto-platform && docker compose --profile all up -d && ./keycloak/apply-partials.sh
```

- Flyway runs on startup against `src/main/resources/db/migration`; Hibernate is `ddl-auto: validate`
  in every profile, so schema changes always go through a new migration. A migration that changes a
  column on one of the audited tables must change its `<table>_aud` twin in the same migration.
- Swagger UI: `http://localhost:8083/swagger-ui.html` (`dev` profile); OpenAPI JSON: `/v3/api-docs`.
- Virtual threads are on (`SPRING_THREADS_VIRTUAL_ENABLED`, see `docs/01-architecture.md`, Threads):
  the limit is the connection pool (`DATABASE_POOL_MAX_SIZE`, 10), not the threads; `outbox-dispatch`
  stays one platform thread on purpose. The `@Scheduled` jobs run on a pool of 4 (`SchedulingConfiguration`,
  `SPRING_TASK_SCHEDULING_POOL_SIZE`), virtual threads or not, because Boot's scheduler runs every
  `fixedDelay` on a single thread and a relay or a stock retry that waited stopped the heartbeat of the
  background operations. A request waits at most `DATABASE_POOL_CONNECTION_TIMEOUT` (10000 ms,
  below the gateway's 15 s) for a connection, and then it is 503 `APP-503`.
- Profiles: `dev`, `test`, `prod`, selected via `SPRING_PROFILES_ACTIVE`. Local port is **8083**
  (`dev`); the container listens on 8080 and `mto-platform` publishes it on 8083.

## Architecture

Three layers under `com.alejandro.mtomaintenance`, the same split as `mto-stock`:

- `domain/model` — framework-free rules: `OrderStateMachine`, `DefectStateMachine`,
  `ShiftStateMachine`, `KilometricRange`, `Quantity`, `WorkloadEstimate`, `DomainValidations`,
  `CrewComposition` (the copy of `mto-resources`' crew rule; returns the reason, does not throw),
  `ShiftQualifications` (nothing expired at the shift's date and a different qualified driver per
  self-propelled vehicle, a bipartite matching; returns the reason too), `ShiftAvailability` (nobody and
  no vehicle unavailable at the shift's date, and the minimum rest between two nights; the reason too).
  An `IllegalArgumentException` from here is turned into a 400 by `DomainGuard` in the services.
- `application` — `dto` (one package per resource), `service` + `service.impl` (package-private
  impls behind public interfaces; `MaintenanceLookups`, `ShiftRules`, `ShiftCrew`, `ChecklistRules`,
  `MaintenanceScope` (the execution packages whoever writes may write in, 403 `SCP-403`),
  `MaterialStockSynchronizer` (with `StockLine`, the detached copy a line's stock conversation runs
  on) and `MaterialLineFactory` are shared helpers; `BudgetedOperations` runs the background
  operations; the `IncomingEvent*` pipeline, `IdempotentIncomingEventProcessor` →
  `DispatchingIncomingEventHandler` → `ResourcesPersonHandler`/`ResourcesVehicleHandler`/
  `ResourcesTeamHandler`/`ResourcesInstrumentHandler`, applies the events of `mto-resources`), `mapper` (MapStruct,
  **entity → response only**: entities are built in the services with their Lombok builders because
  MapStruct cannot call the protected constructors), `exception`.
- `infrastructure` — `persistence.entity` (JPA), `persistence.repository` (Spring Data + native
  upserts), `persistence.specification`, `persistence.audit` (Envers, `BackgroundOperationContext`),
  `web` (`PreferHeader`, `OperationResponses`), `web.controller`, `web.exception`
  (`ApiOperationErrorTranslator` too), `messaging.rabbitmq` (the two consumers,
  `MasterDataEventConsumer` and `ResourcesEventConsumer`, `ResourcesRabbitMqNames` and
  `MaintenanceRabbitMqNames`),
  `messaging.outbox` (the outbox of the own events: a copy of `mto-configuration`'s `core/outbox`
  plus the envelope factory, `MessageContextResolver` and `OutboxDomainEventPublisher`), `stock`
  (the `RestClientStockClient`), `export` (the POI and OpenPDF writers).
- `configuration` — security (Keycloak resource server), `rabbitmq` (both channels,
  `ResourcesRabbitProperties`), `messaging` (signature and signer), `outbox` (every outbox piece as a
  `@Bean`, gone with `app.rabbitmq.enabled=false`), `events` (the daily `PreventiveDueSoonService`
  scheduler), `async` (`AsyncConfiguration`: the `applicationTaskExecutor`, a virtual thread per task
  with the caller's `SecurityContext` and MDC through `MdcTaskDecorator`; `OperationsProperties`,
  `app.operations.*`; `OperationsSchedulingConfiguration`, the heartbeat, abandon check and purge),
  `scheduling` (`SchedulingConfiguration`, the pool the `@Scheduled` jobs run in),
  `reports` (`ReportProperties`, the report time zone), `stock` (`StockProperties`,
  `StockClientConfiguration`, `StockSyncProperties` for `app.stock.sync.*`), JPA auditing, OpenAPI.

### Domain in one paragraph

A `CatenaryAsset` is what maintenance is done on: a `TRACK_SECTION` (created through the API, a kp
range on a track, `MAIN` or `DIVERTED`), or a `PROFILE`, `DISCONNECTOR` or `SECTION_INSULATOR`
synchronized from `mto-configuration` (`source_service` + `type` + `source_entity_id`, `V26`: the id
alone repeats between a profile, a disconnector and an insulator; never created through
the API, only `description`/`enabled`/`preventiveIntervalDays` editable; the rest is accepted only with
the value it already has). `enabled` is the sum of two
voices: `enabledAtSource` (only the events write it) and `disabledLocally` (only `DELETE` and `PUT`
write it; no event undoes it), kept together by a `CHECK`; `PUT enabled=false` needs
`maintenance-delete` like the `DELETE`. A disconnector on a pole takes its package from its
profile, and its track too unless its event brings its own (`ownTrack`, `V14`: in a bundle of tracks
it may hang from the pole of one track and switch another), and an insulator or a disconnector
without a pole (which brings its own kp and track since `V26` of `mto-configuration`) its package
from the profiles of its track, because the source publishes no package for them
(`docs/06-messaging.md`); a disconnector with neither a pole nor a track, and only it, is of the package of its
station (`station.executionPackageId`). A disconnector that puts
two tracks in parallel also brings the other one (`connectedTrackId`, `V27` of `mto-configuration`),
in the same column as an insulator's; `GET /assets?trackId=` finds an asset on either of its two tracks
(`CatenaryAssetSpecification.onTrack`), as the reports by track do. A disconnector may belong to no station (`station: null`, on open
track, in a neutral section or a substation): its track never comes from the station. A `SECTION_INSULATOR`
carries besides its two tracks, its `installationType` (`TRACK_CONNECTION` / `IN_TRACK`) and its
turnouts (`catenary_asset_switch`: `W31` at its kp with its `1:9` rate) — a turnout is part of the
insulator, not an asset of its own, so there is no new `CatenaryAssetType`. A `MaintenanceOrder`
(`PREVENTIVE`, `CORRECTIVE`, `INSPECTION`, `URGENT`) targets one asset and moves
`DRAFT → PLANNED → ASSIGNED → IN_PROGRESS → COMPLETED` (or `CANCELLED`); `URGENT` is the only type
that jumps `DRAFT → IN_PROGRESS` and is born `CRITICAL`. A preventive order on a `TRACK_SECTION`
generates one `MaintenanceTask` per enabled `PROFILE` in the range (`POST /orders/{id}/tasks/generate`;
with `assetTypes` also one per `SECTION_INSULATOR` or `DISCONNECTOR` touching it, its own track's or one connecting to it),
and with `selections` any order mixes profiles, insulators and disconnectors of other sections, other
tracks or the whole execution package: **an order is of one package** (its stock project and the
monthly report are) and may cover several of its tracks; what is of another package goes in another
order. `PreventiveTaskSelector` decides what fits and what is skipped (already in the order, of
another package, open in another open preventive order, without a task type), `dryRun` previews it,
and generations of one package queue twice: in one instance on a `ReentrantLock` per scope
(`GenerationLocks`), waited for before the transaction opens, so without a connection; inside the
transaction on the PostgreSQL advisory locks, which is what holds between instances: one shared by
every generation and taken exclusively by an order without a package (which may take assets of any),
then the package's (`pg_advisory_xact_lock`, the one a task added by hand takes too), then one per
asset without a package, after which the selection is repeated. A task added by hand follows the
generation's rules too: no asset of another package, and in a preventive no asset with an open task
in another open preventive order (400); an order with tasks of its package does not move to another.
Every advisory key is the 64-bit `AdvisoryLockKeys.of(name)` (SHA-256), never a 32-bit `hashCode`; with

`Prefer: respond-async` one that does not finish in time answers 202 with a background operation
(`BudgetedOperations`, `GET /operations/{id}`, a deployment-wide cap, 429 `OPS-429`). Each task carries the
`MaintenanceTaskType`s performed (the `RG-xx`/`RP-xx` catalogue of the OCS plan, with standard
minutes that feed `WorkloadEstimator`; by default groups 1, 2 and 4 on a profile, `RG-03` and
`RP-02` on an insulator plus `RG-04` and `RP-03` when it has turnouts (`switches`), `RP-07` on a
disconnector plus `RP-06` when its `driveType` (`V16`) is `MOTOR` and `RG-06` when its
`disconnectorFunction` (`V17`) is `SurgeA`, a surge arrester). The only thing of a task type that changes
through the API is the equipment it requires (`requiredEquipment`, `V24`: `INSULATED_PLATFORM`,
`EARTHING`; `PATCH /task-types/{code}` with `maintenance-supervise`, nothing seeded): such a task is
assigned, started and completed only in a shift that carries it (a vehicle with that capability, or an
active `EARTHING_POLE` for earthing; `ShiftRules.requireEquipment`, 409 `SHF-001`), and a shift change
that takes it away from an assigned open task is refused.
A `MaintenanceTeam` is made of people and vehicles of `mto-resources` and is not invented here: it is
synchronized from `mto-resources` (`V19`: leader, supervisor, linemen, packages and, `V30`, its
vehicles, `maintenance_team_vehicle`, the main one being the default vehicle; no base), which adopts
the local team of its code on its first event, or local, of before (`A`/`B` seeded). `POST /teams`
and `PUT /teams/{id}` are always 409 `TEA-001` (`TeamOfResourcesException`: teams are created in
Recursos > Organigrama), and **a new order or shift, an `assign` or a team change takes only an active
team of `mto-resources`** (`MaintenanceLookups.assignableTeam`, the same 409; the team an order or a
shift already carries is not checked again, so a local one stays where it was).
An order of a synchronized team left without a user goes to the username of its leader
(`fillLeader`, at creation, `assign` and a team change; an explicit user wins), and an `assignedUser`
given explicitly from now on is the username of an active `crew_person`
(`MaintenanceLookups.assignableUser`, without case; 400 `VAL-001` naming `assignedUser`; the one the
order already has is not checked again); the same for the `assignedUser` of a task at its creation and its
`PATCH`, never at `start`, which says who did it; a person whose Keycloak user is disabled, `user_enabled`
false, is refused too, an unknown one is not).
Tasks are executed inside a `MaintenanceShift` (team, night window, possession `PARTIAL`/`FULL`, one
or more tracks) with its crew and vehicles of `mto-resources` (`V20`, copied from a synchronized team
when not given: leader, supervisor, linemen and all its vehicles that have arrived). `ShiftCrew` keeps them in rule, 409 `SHF-001`: at most 6 linemen, the leader not
among them and not a `WORKER`, everyone active, every vehicle active and available, one that neither
moves by itself nor is portable with a towing one, the crew within the seats (only when every
self-propelled vehicle declares them), no vehicle, leader, lineman or instrument in two open shifts
of one date (advisory locks), and nothing expired at the `shiftDate` (`ShiftQualifications`, `V23`: a
qualification of the leader, the supervisor or a lineman, a document of a vehicle, the calibration of
an instrument, or an instrument retired; `expiresOn < shiftDate`), nobody and no vehicle unavailable at
the `shiftDate` (`ShiftAvailability`, `V24`: the absences of a person and the repairs that immobilise a
vehicle, published by `mto-resources` as `unavailable [{from, to}]` without their reason), at least
`app.shifts.minimum-rest` (12 h) between two nights of the leader or a lineman (the shift before and
after, actual hours else planned; under the same person locks); to start and while `IN_PROGRESS`, a
leader and 2 to 6 linemen (`CrewComposition`; to start always, `ShiftCrew.checkToStart`: a shift does
not start without a crew; while `IN_PROGRESS` only on a shift with a crew, `hasCrew()`, so one
started without it before goes on), and a
different person of the crew holding the qualification its model requires for each self-propelled
vehicle (a matching, not a loop). A shift also carries its instruments of `mto-resources`
(`instrumentIds`, a set; unknown is 404 `MSI-404`). Closing says where each vehicle was
left (`parkings`: a site, a track and kp, or a text; a rail-only one never by text alone), and
starting, closing and cancelling publish `shift.started`/`closed`/`cancelled`, which `mto-resources`
reads to move the vehicles. Writing may be limited by execution package (`MaintenanceScope`, `V24`):
the person of the token in `crew_person` (by username) writes only in the packages of the synchronized
teams they lead, supervise, chief-supervise or ride in; no record, the categories `CHIEF_MAINTENANCE`/
`CHIEF_CONSTRUCTION`/`PROJECT_MANAGER` or `app.scope.enabled=false` has no limit, and reading never
has. Every write of orders (and their tasks and material lines), shifts, inspections, defects and
assets checks it first: 403 `SCP-403`. A task can
only be completed with the order and a shift covering its track both `IN_PROGRESS`, a task type that requires
full possession cannot be done in a `PARTIAL` shift, and a `DIVERTED` section only accepts `FULL`
shifts. Completing a task can record `CatenaryDefect`s inline (`RESOLVED` in the shift if the work
was finished, `OPEN` with `repairPlannedDate` if not); one resolved afterwards may declare the shift
where it was corrected (`resolvedInShiftId`, which lifts the "linked order `COMPLETED`" rule), under
the rule of an inspection's shift and within the scope of whoever writes. A `MaintenanceInspection` copies the active
`InspectionTemplate` of the asset type into its items (its own rows, plus the id of the version copied; a type without an active
template gives an inspection without items; recorded in a shift, one `IN_PROGRESS` or
`CLOSED` on its asset's track or the connected one, it appears in that shift's report), and can create a defect and a corrective
order (both idempotent). Every material line (`MaintenanceMaterialUsage`) is reserved in
`mto-stock` when the order is planned, consumed when it is completed and, when it is cancelled,
settled by the same step as the completion (what the line already used leaves the warehouse and only
the rest is released; one that used nothing is released whole), all the lines of the transition at once; a failure leaves the line `FAILED` (stock did not
answer) or `REJECTED` (it said no, with its reason) and `POST .../materials/{id}/sync` retries. A line
registered by mistake is removed with `DELETE .../materials/{id}` (a physical delete that Envers keeps
as a DELETED revision), releasing its reservation first; it is never cancelled.

### Persistence rules

- Lazy associations are loaded in batches (`hibernate.default_batch_fetch_size: 100`, `application.yaml`): the
  answer of an order walks its tasks and the task types and asset of each, and without it that was a
  statement per task. `V29` holds the indexes of what grows (the `_aud` lookups of the history by the
  parent's column, the shift report, the reports by date; `docs/03-database.md`): an audited collection
  added to an entity needs its index on the parent's column in its `_aud` twin.
- UUID ids, `AuditableEntity` (`created_at`/`updated_at`/`created_by`/`updated_by`), snake_case
  tables, PostgreSQL enums for every status/type, `numeric(12,3)` for kp, `numeric(19,6)` for
  quantities, `timestamptz` for instants.
- Ids of `mto-configuration` entities are `bigint` columns (`track_id`, `station_id`,
  `execution_package_id`, `parking_track_id`); ids of `mto-stock` entities are `uuid` columns
  (`material_id`, `warehouse_id`, `stock_reservation_id`, `stock_project_id`); ids of `mto-resources`
  are `uuid` too, the primary key of its snapshots (`crew_person`, `fleet_vehicle`, `maintenance_instrument`), a team's
  `source_entity_id`, and `default_vehicle_id`/`parking_site_id` without FK. Its enums are `varchar`.
- Codes come from sequences (`MO-000001`, `SH-`, `INS-`, `DEF-`), never from `MAX + 1`.
- `CatenaryAssetRepository.upsertFromMasterData`/`deactivateFromMasterData` are native SQL with the
  sequence watermark inside the `WHERE` (never read-then-write), which is why master-data changes
  leave no Envers revision. The row is that of `(source_service, type, source_entity_id)` (`V26`):
  anything that looks an asset up by its source says its type. They write `enabled_at_source` and recompute `enabled`, never
  `disabled_locally`; `deactivateByTrack` advances the watermark of what it disables (the sequence of
  `mto-configuration` is global). The same goes for `crew_person`, `fleet_vehicle`,
  `maintenance_instrument` and the synchronized team (`upsertFromResources`, watermark = the
  `sequenceNumber` of the `mto-resources` outbox, not its `version`; the `jsonb` qualifications and
  documents of `V23`, the `unavailable` periods and capabilities of `V24` and the Keycloak user of a
  person, `user_id`/`user_enabled`, of `V30` go in the same statement, and an event without the key
  keeps the stored ones; the vehicles of a team, `V30`, are replaced whole behind the team's upsert,
  like its linemen, and an event without `vehicles` leaves the default vehicle as the only one),
  and for `background_operation` (`V21`), whose cap and turn per scope are decided by row count inside
  the writing statement. **The outcome of the work wins over an abandon**: the row count of
  `markSucceeded`/`markFailed` is read, and an operation given up for abandoned (`OPS-410`,
  `abandoned_at`, `V27`) while it worked ends with what its work did (`markSucceededAfterAbandon`,
  `markFailedAfterAbandon`, a WARN; `abandonedAt` stays in the answer); a result that cannot be recorded
  is retried, never turned into a failure, and the abandon check beats first for its own process.
- `maintenance_status_history` is append-only and not audited; `order_id`/`defect_id` with a
  `CHECK` that exactly one is set.
- Every entity edited through the API extends `VersionedEntity` (`@Version`, `V11`): its response
  carries `version`, its `PUT`/`PATCH` accept it (a stale one is 409 `CON-001`, checked by hand with
  `StaleVersionException.check` because `@Version` does not see it within one transaction), and any
  native SQL writing those tables must bump it. `PUT` never empties a field; `PATCH` with
  `application/merge-patch+json` does (`MergePatch`, read by `MergePatchArgumentResolver`), and each
  service lists what it may empty (`PatchRules.requireClearable`). `update` is `patch` with
  `MergePatch.of(request)`: there is one code path per resource.
- An `InspectionTemplate` is versioned per asset type and written through the API since `V28`
  (`InspectionTemplateServiceImpl`, `maintenance-supervise` on top of `maintenance-write`). **A version
  never changes what an inspection copies from it** (asset type, number, items: `updatable = false`, the
  items `@Immutable`): changing a checklist is `POST /inspection-templates` with the whole item list, the
  next version of its type, born active, replacing the active one. In place only `name` and `active`
  change (`PATCH`). At most one active per asset type, kept by `uq_inspection_template_active_asset_type`
  (a partial unique index); every write takes the advisory lock of its asset type first and deactivates
  and flushes the active one before activating another, never the other way round. Nothing is deleted
  (inspections reference their version). Its optimistic lock is the column `lock_version` and the key
  `lockVersion`, **not** `version`, which here is the number of the template version and stays so in
  the response (both web apps read it): `InspectionTemplate.getVersion()` is the lock,
  `getTemplateVersion()` the number.

### Messaging

Consumer of the master-data channel of `mto-configuration` (`mto.master-data.exchange`, own queue
`mto.maintenance.master-data.queue` with DLX/DLQ; this queue and the resources one below are `classic`
by default and `quorum` with `app.rabbitmq.queues.type`, as on OpenShift, with `x-delivery-limit` 5 —
`ConsumerQueueProperties`, which declares them exactly as before when `classic`, because a new argument
on an existing queue is refused by the broker) through the same idempotent **inbox** as
`mto-stock` (`inbox_message`, unique `(message_id, source_service)`). Six `MasterDataEntityHandler`s:
`profile`, `disconnector`, `section-insulator` (upsert/deactivate assets), `track` (its name; `DELETED`
deactivates every asset on it) and `execution-package` and `station` (only their names, `V31`:
`infrastructure_name`, native upsert with the watermark, never deleted). The other three entity names
(`cantilever`, `steady-arm` and, since `V28` of `mto-configuration`, `track-access-point`, which
`mto-resources` consumes) are logged and ignored. Since its `V29` a pole may carry several
disconnectors: each is its own asset, and the profile event's `disconnectors` (and `disconnector`) are
not read here.
The contract is owned by `mto-configuration`; see `docs/06-messaging.md` before touching
`application/dto/messaging`. `inbox_message` is purged once a day (`InboxPurgeService`,
`configuration/inbox`, `app.inbox.*`): `PROCESSED` rows after `retention` (30 days, from
`processed_at`), `FAILED` ones after `failed-retention` (90 days), in batches with `skip locked`; off
in the tests (`app.inbox.purge.enabled=false`), which call it. A purged message is a forgotten one:
`InboxMessageServiceImpl.process` inserts again when its claim finds no row, and a late duplicate is
stopped by the sequence watermark of each upsert, not by the inbox.

Consumer of `mto-resources` too (`mto.resources.exchange`, own queue
`mto.maintenance.resources.queue` bound to `mto.resources.{person,team,vehicle,instrument}.*`, with DLX/DLQ,
`app.rabbitmq.resources.*`) through the same inbox (`source_service = mto-resources`):
`ResourcesEventConsumer` checks the signature, the `origin` and that `data` has `entityName` and
`eventName`, and `DispatchingIncomingEventHandler` routes by source and entity to the
`IncomingEventHandler`s `person` (with its `qualifications`, `unavailable`, `userId` and `userEnabled`), `vehicle` (with its
`documents`, `type.requiredDriverQualification`, `type.capabilities` and `unavailable`), `team` (with its `vehicles` and its
`chiefSupervisor`; only `MAINTENANCE` teams; the people a team carries are
inserted with `ON CONFLICT DO NOTHING` until their own event arrives) and `instrument` (`V23`). Its
expiry warnings (`qualification.*`, `vehicle-document.*`, `calibration.*`) are not bound here: the
shift reads the dates from the snapshot. This queue must
exist before `mto-resources` publishes (`mandatory=true` there): deploy this service first.

The examples both producers version are copied here, as `mto-notification` and `mto-resources` copy
theirs: `src/test/resources/contracts/mto-configuration/` (the six entities with a handler) and
`contracts/mto-resources/` (`person`, `team`, `vehicle` and `instrument`, their three events), from each
producer's `docs/messaging/examples/`. `MessagingLayerTest` reads every copied file with the channel's
converter and the real consumer, and `MasterDataAssetSyncDataJpaTest` takes them through the consumer,
the inbox and their handler to the row and asserts what this service reads: a change of those examples
is copied here in the same change.

Producer of its own events for `mto-notification` (`mto.maintenance.exchange`, routing key
`mto.maintenance.<entity>.<event>`, no queue here). **`DomainEventPublisher.publish` is the only
door, and it is called inside the business transaction**: the event goes to `outbox_message`
(`V13`) with the change and the relay publishes it afterwards with publisher confirms
(`OutboxRabbitPublisher` refuses to start without them). The relay renews the claim of each message
before publishing it and does not publish one that is no longer its own, counts the attempt at claim
time (a message that kills it also ends `FAILED`) and drains what there is within
`app.outbox.pass-time-budget` (30 s); timeouts that contradict each other stop the startup
(`OutboxProperties.validate()`, `docs/06-messaging.md`, *The outbox*). The hooks: `StatusHistoryServiceImpl`
(`order.created`/`status-changed`/`reassigned`, `defect.created`/`status-changed`: every order and
defect transition passes through it), `MaintenanceShiftServiceImpl.start/close/cancel`
(`shift.started`/`closed`/`cancelled`, with the crew, the vehicles and where each was left, and at the
end the instruments' ids and codes: also
read by `mto-resources`, through its own queue on `mto.maintenance.shift.*`),
`MaterialStockSynchronizer.record` (`material.rejected`/`in-doubt`/`failed`, only when the line's
state changes: the 5-minute retry must not publish one per round),
`CatenaryAssetServiceImpl.disable/patch` (`asset.disabled`, once), `MaintenanceInspectionServiceImpl`
(`inspection.created`/`item-failed`/`defect-created`/`corrective-order-created`) and the daily
`PreventiveDueSoonService` (`preventive.due-soon`, advisory lock, `operationId` from the date). The
names and `values` of every event live in `MaintenanceEvents` and nowhere else; the envelope is the
`AsynchronousMessage` of `mto-configuration` plus `actor` (`PERSON`/`SERVICE`/`SYSTEM`, from the
token) and `correlationId` (`X-Correlation-Id` of the request, else the master-data message id, else
the one a background operation copied from its request, as Envers stores it), both read by
`MessageContextResolver` when the event is created. **Keys are only
added**; a new key or event changes its example in `docs/messaging/examples/` in the same commit
(`MessagingContractExamplesTest` compares them with the real factory;
`MESSAGING_EXAMPLES_WRITE=true` regenerates them). `DomainEvent` rejects any key that smells like a
secret. With `app.rabbitmq.enabled=false` the publisher is the `NoOpDomainEventPublisher` and no
outbox bean exists.

### Stock integration

`StockClient` (interface in `application/service`) is the only door to `mto-stock`.
`RestClientStockClient` authenticates with the Keycloak service account `mto-maintenance-svc`
(`client_credentials`, audience `mto-stock-api`) and runs every call inside the Spring Cloud
circuit breaker `stock` (Resilience4j, tuned with `app.stock.circuit-breaker.*`; with virtual threads
on, `StockCircuitBreakerExecutorConfiguration` gives each call a virtual thread, because the breaker
runs it on its own executor, a platform pool the flag does not reach). Its token manager
is built by `StockClientConfiguration` itself, never taken from the context: the one Spring Security
registers by default needs an HTTP request in course, and these calls run on the breaker's thread or
the scheduled retry (`servletRequest cannot be null`, every line `FAILED`), and its token request has
a timeout (`KeycloakHttpClients.clientCredentialsProvider`, `app.keycloak.http.token-*`, 2 s / 5 s, the
classes of `mto-resources`: Spring Security's default token client has none, and a Keycloak that never
answered was only cut by the breaker's 10 s); past it, an `OAuth2AuthorizationException` that is a
`StockUnavailableException` like any outage. The JWK Set is downloaded with 2 s / 3 s
(`app.keycloak.http.jwk-set-*`), and a zero timeout stops the startup (`docs/01-architecture.md`,
*Deadlines of what waits for others*). A failure is one
of two exceptions. `StockRejectedException` means stock answered no: a 4xx other than
401/403/408/429, carrying stock's `errorCode` (409 `STK-001` is no stock). `RestClientStockClient.isRejection`
is also the predicate the breaker ignores, so rejections never open it. Everything else (network,
timeout, 5xx, open circuit, the service account refused) is `StockUnavailableException`.
`MaterialStockSynchronizer` turns them into a `REJECTED` or `FAILED` line instead of failing the
order transition, and before consuming or releasing a line that has a reservation it asks stock how
that reservation is (`findReservation`), so a retry never consumes or releases twice (the table is in
`docs/02-domain-model.md`). A reservation or an output whose answer was lost cannot be asked about, so
`reserve` and `output` carry an `Idempotency-Key` (`MaterialStockSynchronizer.idempotencyKey`: the line,
the request and, for `reserve`, the previous reservation — never the body), and stock returns what it
already did instead of doing it twice. Both also say the order they come from, `origin {type:
"MAINTENANCE_ORDER", id, code}` (`StockOrigin`, built by `StockLine.origin()` from the id and the code of
the line's order, copied in the transaction thread like `orderCode`; the three keys or none), which is
what the warehouse screens link to the order: `mto-stock` does not count it in the fingerprint of a
retry, so it was added without touching the key, the `externalReference` (the order code) or the notes,
and a consumed reservation (`POST /reservations/{id}/consume`, no body) gives its origin to the output
stock writes. The line marks the request in doubt before sending it
(`stockRequestInDoubt`, `V12`), and anything done next with it against stock — `sync`, `start`,
`complete`, `cancel`, removing it — first repeats that request with the same key and body
(`confirmReservation`, or `settle` for an output). Meanwhile what travels in it cannot change: the
line's planned and consumed quantities and the order's stock project answer 409 `MAT-001`. The body
must also come out the same: no timestamp, and the same notes whichever path reaches the direct
output. `StockSyncRetryService` retries every `FAILED` line every 5 minutes (`StockSyncRetryConfiguration`,
`app.stock.sync-retry.*`, off with stock off and in tests), leaving out those changed in the last minute
(a line cut by a deadline may still have its call in the air), stopping at the first one stock does not
answer and resuming after it: that settles a request in doubt while `mto-stock` still remembers its
key (30 days). With several instances one round runs at a time: it holds a PostgreSQL advisory lock
of **session** (`SessionAdvisoryLock`, one connection set aside outside any transaction, because each
line syncs in its own transaction and an `xact` lock would not outlive the first), and an instance
that does not get it skips the round. Completing an order rejected for such lines (`UnsyncedMaterialsException`)
and an explicit `sync` keep what stock already did (`noRollbackFor`). `NoOpStockClient` replaces it
with `app.stock.enabled=false`.

An order transition (`reserveAll` on plan and start, `consumeAll`, `releaseAll`) talks to stock for
all its lines at once, each on a virtual thread (at most `app.stock.sync.parallelism`, 4) under one
deadline (`app.stock.sync.deadline`, 10 s, counted from before the order's stock project is resolved, so
the transition stays below the gateway's 15 s read timeout). Each conversation runs on a `StockLine`, a copy that never
touches the entity or the database; the transaction thread applies it back and publishes, in line
order. A line not answered by the deadline is cut (`StockLine.cancel`: its thread sends nothing more
to stock) and left `FAILED` with what it had in doubt, the order goes on, and after commit
`DeferredStockSyncListener` (`StockLinesDeferred`) retries those lines at once through
`StockSyncRetryService.retryLines`, once their call in the air is over (30 s at most),
`app.stock.sync.immediate-retry`. The one-line paths (`syncNow`, `releaseNow`, `reserve(usage)`,
`consume`/`release` of one line) stay synchronous on the caller's thread.

### Dashboard and map

`GET /reports/dashboard` and `GET /reports/map` (`MaintenanceOverviewController`) are one reading told in two
ways: `MaintenanceOverviewReader` applies the rules once (what is `CHECKED`, `IN_PROGRESS` or `PENDING` in a
`ReportPeriod`, which defects were open in it) and `DashboardAssembler` (`ProgressStatistics`,
`DefectStatistics`) and `MapAssembler` (`MapTrackAssembler`, `MapMatcher`) count and place it, so a figure of
the dashboard is always the one of what the map paints (`docs/02-domain-model.md`, *Dashboard and map*). A new
figure goes into an assembler, never into a query of its own; the queries are the plain projections of
`MaintenanceOverviewRepository`, bounded by `OverviewScope`. The place of each thing on its track is
`TrackAxis` (`domain/model`): the poles in physical order (`order_in_track`, `V31`), a jump of the kilometrage
is not a span. The filters of the map remove nothing, they set `matches`; what belongs to no track comes with
`trackId: null`. The names are `infrastructure_name`, and `#id` in a report without one.

### Report export

The reports (`GET /shifts/{id}/report`, `/reports/progress`, `/reports/monthly`, `/reports/dashboard` and `/reports/map`) take
`?format=json|xlsx|pdf`, `json` by default: same routes, same `MAINTENANCE_READ` rule, unchanged JSON
contract. Each report is turned into one format-neutral `ReportDocument`
(`application/dto/export`: header pairs, an optional table, totals, titled appendix tables — the
shift's inspections, its crew, its vehicles with where each was left and its instruments with their
calibration, each a sheet of its own in the .xlsx —, typed `ReportValue`s) by its
layout in `application/service/impl`, and `ReportExportServiceImpl` hands it to the `ReportExporter`
of the requested format. The exporters are `@Component`s indexed by format at startup — the same
registry-by-key as the master-data handlers, failing the startup on a duplicate or a missing one — so
POI and OpenPDF live only in `infrastructure/export` and a new format is one class plus one
`ReportFormat` constant, with no controller change. A document may carry
figures (`ReportFigure`, sealed and format-neutral like the values; their colours, `ReportTone`, are the ones
of the web apps): `DashboardReportLayout`, `MapReportLayout` and what they share, `TrackFigures`, build them,
`PdfFigureWriter` draws them and `XlsxFigureWriter` turns them into **native Excel charts** over their
`Chart data` sheet and tracks of painted cells; every text of them is a label of `ReportLabels`, in English.
An appendix may be only of the workbook (`Appendix.printed`). Headers are in English on purpose (the catalogue
and the enum values printed in the cells already are); see `ReportLayouts` for that. Instants are
printed in `app.reports.time-zone` (`Asia/Jerusalem` by default, `ReportProperties`), turned into dates
only by `ReportTime`, and `MaintenanceReportServiceImpl` cuts its months and inspection days in the
same zone: one property for both halves, so a row and the counter that counts it never fall on
different days. The JSON stays UTC. `docs/04-rest-api.md` documents the parameter, the file names
and the columns the PDF leaves out.

### Auditing

Envers on `CatenaryAsset`, `MaintenanceOrder`, `MaintenanceTask` (+ its task-type join), `MaintenanceShift` (+ its track, blocking-disconnector, lineman and instrument collections),
`MaintenanceShiftVehicle` (a vehicle of a shift and where it was left, `V20`), `MaintenanceTaskCheckItem`,
`MaintenanceInspection`, `MaintenanceInspectionItem`, `CatenaryDefect`, `MaintenanceMaterialUsage`.
Not audited on purpose: `MaintenanceStatusHistory`
(append-only), `InboxMessage` and `CatenaryAssetSwitch` (written only from master data), `CrewPerson`,
`FleetVehicle` and `MaintenanceInstrument` (snapshots of `mto-resources`, native SQL only), `BackgroundOperation` and
`OutboxMessage` (their own history), `MaintenanceTeam`, `MaintenanceTaskType`,
`InspectionTemplate`/`Item` (catalogues; a template is written through the API, but its history is its versions, which never
change their items and say who created each). `JpaEntityModelTest` guards the split. History at
`GET /<resource>/{id}/revisions`. The `asset` of an order, a task, an inspection and a defect is
`@Audited(targetAuditMode = NOT_AUDITED)`: an asset that only arrived
by master data has no revision (native SQL), so a revision reads it as it is now instead of looking
for it in `catenary_asset_aud` and failing (`EnversAuditDataJpaTest`). **Envers honours that mode only on a
to-one relation**: on a collection whose target is an audited entity it joins the target's `_aud` twin
whatever the annotation says, and what has no revision silently disappears from the history. So a shift
keeps the **ids** of its blocking disconnectors (`blockingDisconnectorIds`, an `@ElementCollection` like
`trackIds`, same `maintenance_shift_disconnector` tables) and `MaintenanceShiftServiceImpl.response` reads
those assets as they are now (`MaintenanceLookups.assets`; one read for a whole page of the list), also
for each revision. Never a `@ManyToMany`/`@OneToMany` with `NOT_AUDITED` towards an audited entity
(`JpaEntityModelTest` refuses it). The leader, supervisor,
linemen and instruments of a shift and the vehicle of each `MaintenanceShiftVehicle` are `NOT_AUDITED`
targets for the same reason (`JpaEntityModelTest` guards them). A shift's vehicles are `@OrderBy("id ASC")`, never by an audit column: Envers applies the
`@OrderBy` to `maintenance_shift_vehicle_aud`, which has none; `vehiclesByCode()` orders what is shown.
A background operation keeps its request's source, URI and correlation in its revisions
(`BackgroundOperationContext`, read by `AuditRevisionListener`).

### Testing

- `PostgreSQLTestContainer` (in `support/`) starts `postgres:17-alpine` with Testcontainers, or uses
  `TEST_DATABASE_URL`/`TEST_DATABASE_USERNAME`/`TEST_DATABASE_PASSWORD` when set (no Docker needed).
  It caps the Hikari pool at 5 connections: every context Spring caches keeps its pool open, and with
  the production 10 a dozen contexts pass PostgreSQL's 100 `max_connections`.
- `MtoMaintenanceApplicationTests` boots the whole context against a real PostgreSQL and asserts
  every business service bean is present, `spring.threads.virtual.enabled`, that the background
  executor runs on virtual threads with the caller's identity and that two `@Scheduled` jobs run at the
  same time with virtual threads and without.
- One class per layer: `BusinessLayerTest`, `RestControllerLayerTest` +
  `MaintenanceOrderControllerMockMvcTest` + `ReportExportControllerMockMvcTest` (a `@WebMvcTest`
  slice only loads the controllers it names, so the export endpoints cannot live in the order one),
  `ReportExportLayerTest` (reopens the generated .xlsx with POI and the .pdf with OpenPDF; the dashboard and
  the map from `support/OverviewSamples`, already calculated, with their charts and their painted poles),
  `PersistenceLayerTest` +
  `InboxMessageRepositoryDataJpaTest` (the purge statements too) + `MasterDataAssetSyncDataJpaTest`, `EnversAuditDataJpaTest`
  (disables the test transaction on purpose), `MapperLayerTest`, `MessagingLayerTest`,
  `StockClientTest` (also the client as the configuration wires it against a local server: a token
  endpoint that accepts and never answers, and the token client with timeouts still speaking OAuth2;
  the JWK Set that never answers is a method of `SecurityLayerTest`), `DomainModelTest`, `JpaEntityModelTest`, `DtoValidationTest`,
  `GlobalExceptionHandlerTest`, `SecurityLayerTest`, `ApiAuthorizationRulesTest`,
  `MessagingContractExamplesTest` (one JSON per published event) and, for the outbox copied from
  `mto-configuration`, its own tests under `infrastructure/messaging/outbox` (`OutboxRelayDataJpaTest`
  against PostgreSQL, `OutboxWiringTest`, `OutboxRabbitPublisherTest`...). The planned exception of
  the same kind is `BudgetedOperationsDataJpaTest`, the cases of `mto-resources` for its copy of
  `BudgetedOperations`, against PostgreSQL and without the test transaction (each step is its own
  transaction and the work runs on a virtual thread). Add a method to the
  matching class instead of a new class; the events of each hook are methods of `BusinessLayerTest`
  (`RecordingEventPublisher`) and the envelope, the actor and the correlation of `MessagingLayerTest`.
  The crew rules (the expiries, the drivers, the availability and the rest too; the matching itself is
  `DomainModelTest`), the scope by execution package (`ScopeMocks`), the equipment of a task type, the
  parallel stock transitions, the deferred retry and the round skipped while another instance holds its lock are methods of `BusinessLayerTest` (the lock itself, against PostgreSQL, of `PersistenceLayerTest`); the resources
  handlers against PostgreSQL (adoption, the watermark, a team of construction, the `jsonb`
  qualifications and documents, the instruments, the `unavailable` periods and capabilities, the
  vehicles of a team and the Keycloak user of a person, the packages of a person's teams) of `MasterDataAssetSyncDataJpaTest`; the resources
  topology of `MessagingLayerTest`; the producers' examples copied in `src/test/resources/contracts/`,
  read by the channel in `MessagingLayerTest` and taken to the row in `MasterDataAssetSyncDataJpaTest`; the shift report's appendices in the real .xlsx and .pdf of
  `ReportExportLayerTest`;
the 202 of `Prefer: respond-async` of `MaintenanceOrderControllerMockMvcTest`. The inspection templates: the
rules of a new version and of its `PATCH` in `BusinessLayerTest`; against PostgreSQL, a version replacing the
active one with an inspection that keeps its items, and eight versions created at once, in
`MasterDataAssetSyncDataJpaTest` (the DataJpa class that can build the package-private services), and the partial
index in `PersistenceLayerTest`; the real routes with their two roles in `MaintenanceOrderControllerMockMvcTest`. The
progress report end to end against PostgreSQL (what counts as worked, with and without a window, by package,
track and type) and the
statements an order with many tasks takes (never one per task) are counted in `MasterDataAssetSyncDataJpaTest`,
where the dashboard and the map are calculated too, over one same fixture (`overviewWork`);
the indexes of `V29` are asserted in `PersistenceLayerTest`, and the history of an order with its tasks and
their types in `EnversAuditDataJpaTest`.
