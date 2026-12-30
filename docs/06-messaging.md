# 06 · Messaging

`mto-maintenance` **consumes** the master-data change events that `mto-configuration` publishes and
the people, teams, vehicles and instruments that `mto-resources` publishes, and **publishes** its own events (an
order created, a defect that changes state, a shift started, closed or cancelled, a material the
warehouse rejects, the preventives about to fall due) for `mto-notification` and, the shifts, for
`mto-resources`. The channels are separate: the master-data contract is owned by `mto-configuration`
(see its `README_MESSAGING.md`) and mirrored here in `application/dto/messaging`; the resources
contract is owned by `mto-resources` (its `docs/06-messaging.md`); the own-events contract is owned
by this repository and documented in [Published events](#published-events).

The examples each producer versions in its `docs/messaging/examples/` are copied in
`src/test/resources/contracts/<producer>/`, only those of the events handled here:
`mto-configuration/` (`profile`, `disconnector`, `section-insulator`, `track`) and `mto-resources/`
(`person`, `team`, `vehicle`, `instrument`: created, updated, deactivated). `MessagingLayerTest` reads
each file with the channel's converter and passes it to the real consumer, and
`MasterDataAssetSyncDataJpaTest` takes them through the consumer, the inbox and the handler to the row
and asserts the keys this service reads. When a producer changes its contract, its examples are copied
here again in the same change, and a key this service reads that moved shows up as a failing test.

## Consumed: master data from `mto-configuration`

### Topology

| | Value |
|---|---|
| Exchange (publisher's) | `mto.master-data.exchange` (topic) |
| Routing key pattern | `mto.master-data.#` (`mto.master-data.<entity>.<created|updated|deleted>`) |
| Queue (own) | `mto.maintenance.master-data.queue` (durable; classic, or quorum, see below) |
| Dead letter | `mto.maintenance.master-data.queue.dlx` → `mto.maintenance.master-data.queue.dlq` (the type of its queue) |

Gated by `app.rabbitmq.enabled` (topology) and `app.rabbitmq.master-data.listener-enabled`
(consumer). With the first off the application starts without a broker (what the tests do).

**Classic or quorum.** `app.rabbitmq.queues.type` (`ConsumerQueueProperties`) says it for both queues
this service consumes, master data and resources, and their DLQs: `classic` by default and locally (one
broker node), `quorum` where RabbitMQ runs as a cluster, as on OpenShift
(`APP_RABBITMQ_QUEUES_TYPE=quorum`), so that a queue survives the loss of a node. With `classic` the
queues are declared exactly as before, without `x-queue-type`: adding the argument to a queue that
already exists would be another declaration and the broker would refuse it. A quorum queue carries
`x-delivery-limit` (`app.rabbitmq.queues.delivery-limit`, 5): nothing rejected is requeued here (the
retries happen inside one delivery and then the message goes to the DLQ), so the broker's count only
grows when a message comes back unacknowledged because the consumer died or lost its connection; five
lets a couple of ordinary restarts through and stops the message that kills the consumer every time.
The DLQs are quorum too, without a limit. Changing the type of an existing queue means deleting it
first (stop the consumer, let it drain, delete, redeploy).

### Envelope

`MasterDataChangedMessage{operationId, referenceId, origin, creationDate, eventType,
data{entityName, entityId, operation, values}, messageHash}` plus the headers `sequenceNumber`
(global, increasing), `messageSignature` and `messageSignatureAlgorithm`. The signature is
verified over the received bytes (`app.messaging.signature.{secret, mode}`, same secret as the
publisher; `OPTIONAL` by default).

### Inbox

`MasterDataEventConsumer` → `IdempotentMasterDataEventProcessor` → `InboxMessageService` → handler.
The idempotency key is `operationId` (fallback: AMQP `message_id`), guaranteed by the unique
constraint `(message_id, source_service)` of `inbox_message` with conditional native updates —
never read-then-write. Recording, claiming, the handler and the `PROCESSED` mark share one
transaction; `recordFailure` runs in its own after it. A message without `data`, `entityName` or
`operation` goes to the DLQ.

**Purge.** `inbox_message` keeps one row per consumed event, with its JSON, for both channels. Once a
day (`app.inbox.purge.cron`, 03:43; `InboxPurgeConfiguration` → `InboxPurgeService`) the rows
`PROCESSED` more than `app.inbox.retention` ago (`APP_INBOX_RETENTION`, 30 days, counted from
`processed_at`) and the `FAILED` ones whose last failure is older than `app.inbox.failed-retention`
(`APP_INBOX_FAILED_RETENTION`, 90 days) are deleted in batches of `app.inbox.purge.batch-size` (500),
each batch its own transaction and `for update skip locked`, so several replicas purge at once
without waiting. The row of an applied message is only needed while the same id may arrive again: a
redelivery by the broker (seconds; after the fifth on a quorum queue, or the first rejection on a
classic one, it is in the DLQ), a retry of the publisher's outbox (a little over an hour with its 20
attempts), or a message somebody redrives by hand from a DLQ or from a `FAILED` outbox row, the only
case that takes days. A republish does not count: it carries a new id. Past the retention a duplicate
would be applied again, and there the sequence watermark inside every upsert discards it, which does
not depend on this table. A failed row protects nothing (a redrive claims it again); it is kept longer
because it says why a message ended in the DLQ. A row purged while its message is being delivered
again is not taken for a duplicate: the claim finds nothing, the message is inserted again and
applied. The purge logs what it deleted and counts it in `inbox.messages.purged{status}`;
`app.inbox.purge.enabled=false` (`APP_INBOX_PURGE_ENABLED`) switches it off, as the tests do.

### Handlers

| Entity | Handler | Effect |
|---|---|---|
| `profile` | `ProfileMasterDataHandler` | Upsert `PROFILE` (`PRF-<id>`, name = `profileId`, kp, `track.id`, `track.executionPackageId`, `sectionings[].code` joined, `orderInTrack` and how many `cantilevers`), then passes its track and package on to its disconnectors and its package to the insulators of its track / deactivate on `DELETED` |
| `disconnector` | `DisconnectorMasterDataHandler` | Upsert `DISCONNECTOR` (`DSC-<id>`, `station.id` or none; on a pole `profile.id` and `profile.kp`, and `track.id` when it switches another track than its pole's; without one its own `kp` and `track.id`; `connectedTrack.id` either way; `driveType` `MOTOR`/`MANUAL`, anything else stored as nothing; `disconnectorFunction.code` as it comes, trimmed, blank stored as nothing), then takes the package from its profile, and the track too unless it brought its own, or without a pole the package of its track, or with neither the one of its station (`station.executionPackageId`) / deactivate |
| `section-insulator` | `SectionInsulatorMasterDataHandler` | Upsert `SECTION_INSULATOR` (`SIN-<id>`, `station.id`, `enabled`, `installationType`, `track.id`, `connectedTrack.id`, kp range) **plus its `switches[]` into `catenary_asset_switch`**, then takes the package of the profiles of its track / deactivate |
| `track` | `TrackMasterDataHandler` | Upsert its name and its package into `infrastructure_name` (`V31`) / `deactivateByTrack(trackId)` on `DELETED` |
| `execution-package`, `station` | `ExecutionPackageMasterDataHandler`, `StationMasterDataHandler` (`InfrastructureNameSynchronizer`) | Upsert the name (`values.name`; of a station also `fullName` and its package) into `infrastructure_name` (`V31`) / nothing: the name of what is gone is kept |
| `cantilever`, `steady-arm`, `track-access-point` (`V28` of `mto-configuration`, for `mto-resources`) | none | logged and ignored |

A pole may carry several disconnectors since `V29` of `mto-configuration` (few, usually two): each is
its own asset with its own `DSC-<id>`, `profile_source_id` is not unique and never was, and the profile
event passes its track and package on to all of them in one statement (`V25` indexes
`(source_service, profile_source_id)` for it). The `disconnectors` list that event gained, like the
single `disconnector` before it, is not read here: each disconnector comes by its own event.

A synchronized asset is identified by `(source_service, type, source_entity_id)` (`V26`), never by
the id alone: `entityId` is the id of the entity in `mto-configuration`, where profiles,
disconnectors and section insulators each have their own sequence starting at 1, so profile 5,
disconnector 5 and insulator 5 are three assets (`PRF-5`, `DSC-5`, `SIN-5`), each with its own
watermark and its own deletion. Every handler says its type (`assetType()`) in whatever it looks up
or writes by source. Until `V26` the key had no type and the second of them to arrive wrote over the
first, or disabled it with its `DELETED`. The migration cannot rebuild those rows
(`docs/03-database.md` says how to recognise them and what it does clear): **after deploying it,
republish `profile`, `disconnector` and `section-insulator` from `mto-configuration`**
(`POST /api/v1/configuration/master-data/republish?entity=…`, one per entity, or everything). The
order does not matter: each event writes the row of its own type, and the track and the package a
disconnector or an insulator takes from the profiles arrive whichever comes first.

Upserts and deactivations are native SQL in `CatenaryAssetRepository` with the `sequenceNumber`
watermark compared inside the `WHERE`: an older event returns 0 rows and is discarded; a missing
sequence applies and keeps the stored watermark; a deletion advances it even on an already
disabled row. Payloads are read tolerantly (`MasterDataPayload`): numbers as strings or numbers,
nested objects, lists of nested objects (`nestedList`), missing keys → `null`; an
`installationType` this side does not know is stored as nothing rather than sent to the DLQ. A
handler runs inside the inbox transaction and must not open its own.

#### Track and package derived from the profiles

The contract leaves two holes that maintenance fills from its own rows, without changing it:

- a **disconnector** event carries its station and its profile (id, name, kp), but not the
  execution package, and usually not the track. Both are the profile's: `profile_source_id` of the
  disconnector is the `source_entity_id` of its `PROFILE` asset (the numeric id `mto-configuration`
  gives the profile; the join always asks for `type = 'PROFILE'`, because a disconnector may carry
  the same number). On a pole, the event carries a `track` only when the disconnector switches
  another track than its pole's: in a bundle of tracks (workshops, depots) it sometimes hangs from
  the pole of one track and isolates another, or joins two that are not the pole's. That track is
  its own (`own_track`, `V14`): it is stored, its profile passes it only the package, and an event
  without it (it switches its pole's track again) takes the profile's back.
  A disconnector **without a pole** (on a substation portal, an earthing one) has `profile: null`,
  and since `V26` of `mto-configuration` its event carries its own `kp` and `track` (`{id, name}`):
  it is stored at that kp and on that track, and takes the package of its track like an insulator.
  An event from before `V26` brings neither, and the asset keeps all three empty. One that puts two
  tracks in parallel (`Disc/PP`, `LoadB/PP`) also carries, since `V27`, the **other** track it joins
  to its own (`connectedTrack`, `{id, name}`), on a pole or without one: it goes to
  `connected_track_id`, the column of the insulator's connected track, so the reports by track find
  it on both tracks and the asset search finds it with `connectedTrackId` too. Its profile never
  touches it, and an event without the key (from before `V27`, or because it no longer has one)
  clears it. Its **station is optional** at the source: one on open track, in a neutral section
  or in a substation belongs to none and arrives with `station: null` (never together with no
  `profile` and no `track`: the source requires one of the three). The asset is stored without a
  station, one that had a station loses it, and nothing here takes the track from the station. The
  **package** of the station (`station.executionPackageId`, a key the event gained later) is the last
  resort: it is only for a disconnector with neither a pole nor a track (on the portals of a
  substation, in a depot), which nothing else places in a package. With a pole or a track theirs
  rules, even while it is not known yet. An event without the key leaves such an asset without a
  package, as before: **those stored earlier get it by republishing `disconnector` once** from
  `mto-configuration`, and a station that moves to another package republishes its disconnectors;
- a **section insulator** event carries its track and the one it connects to, but not the package.
  It is the package of its track, which every profile of that track carries
  (`track.executionPackageId`).

Four native statements in `CatenaryAssetRepository` keep it, after an upsert that was applied and in
the same transaction, whichever event arrives first:

| After the upsert of | Statement | Effect |
|---|---|---|
| a disconnector on a pole | `inheritLocationOfDisconnector` | package of its profile, if it has arrived, and its track unless the disconnector brought its own (`own_track`) |
| a section insulator or a disconnector without a pole | `inheritPackageOfTrack` | package of the last profile received on its track |
| a profile | `propagateLocationToDisconnectors` | its package to its disconnectors, and its track to those without `own_track`: a profile that changes track takes them along |
| a profile | `propagatePackageToAssetsOnTrack` | its package to the insulators and the pole-less disconnectors of its track: a track moved to another package moves them too |

Without them, both types were missing from the progress and monthly reports by package (and the
disconnectors from the progress report by track), from the searches by package or track, and from
the `EP-<package>` stock project of their orders. `V9` filled what was already stored, including
orders, defects and inspections created with the hole. Like the upsert, none of this leaves an
Envers revision. A disconnector whose profile never arrives keeps both empty, and one without a pole
or a track is of the package of its station. A disconnector that leaves its pole changes rule on the next event: its
own kp and track replace the profile's, and the package is that of its new track, never the old one.

A consequence: a track deleted at the source now also disables the disconnectors on it
(`deactivateByTrack`), as it already did with its profiles and insulators. One with `own_track`
goes down with the track it switches and also with the track of its pole: without it there is no
pole left to hang from.

#### The switches of a section insulator

A section insulator normally sits where **two tracks connect**, that is on a turnout; sometimes it
sits in the middle of a single track. Each connection is identified by a turnout labelled `W` and a
number, at a kilometric point, with its turnout rate beside it: `W31 1:9`, `W57 1:8`. They land in
`catenary_asset_switch`, one row per turnout — **not** a new `CatenaryAssetType`: a turnout is part
of the insulator, not something an order is opened on.

The rate travels as `turnoutDenominator` (the `9` of `1:9`) and not as text: the numerator is always
1, and the integer can be ordered and compared. `turnoutRate` also arrives in the payload and is
recomputed here rather than stored.

`enabled` arrives per turnout and **is stored**. A turnout taken out of service still travels in the
event (the source collection filters soft-deleted rows, not disabled ones), and dropping it here
would tell a crew the turnout does not exist instead of that it cannot be used; the shift report
prints it as `W31 1:9 (out of service)`. With no `enabled` key the turnout counts as enabled, like
the asset's own flag.

`start_kp`/`end_kp` are the **minimum and maximum** of the insulator's own kp and its turnouts',
sorted, so `chk_catenary_asset_kp_range` can never fire and the insulator shows up in `?kpFrom/kpTo`.
It gets its own task from `POST /orders/{id}/tasks/generate` when `SECTION_INSULATOR` is among the
`assetTypes` or a selection's type (`RG-03` and `RP-02`, plus `RG-04` and `RP-03` when it has
turnouts), on its own track or on the one it connects with; without them a generation still creates
one per `PROFILE` only, as before. It can also be checked with its own inspection or corrective order.

The block is replaced whole after an applied upsert: the emitter always sends the complete list, so
what arrives is the final state. Two things follow from the order of operations, and both are
tested in `MasterDataAssetSyncDataJpaTest`:

- **A late event does not touch the switches.** The upsert returns 0 rows and the handler returns
  before reaching them, so a stale delivery cannot undo what a newer one applied.
- **Only the section-insulator handler may clear them** (`ownsSwitches()`): a handler that knows
  nothing about turnouts cannot delete the ones that are there, while an empty list from the one
  that does mean the insulator has none left.

## Consumed: resources from `mto-resources`

`mto-resources` owns the people, the organization tree, the fleet and the instruments. A shift needs
four of its entities, the people (`person`), the teams (`team`), the vehicles (`vehicle`) and the
instruments (`instrument`, `V23`), and keeps of each the snapshot it reads (`crew_person`,
`maintenance_team`, `fleet_vehicle`, `V19`; `maintenance_instrument`, `V23`; `02-domain-model.md`,
"Teams", "Shift crew and vehicles" and "Qualifications and expiries"). Nothing here calls
`mto-resources`; it calls nobody either.

### Topology

| | Value |
|---|---|
| Exchange (publisher's) | `mto.resources.exchange` (topic, durable; redeclared with the same attributes) |
| Bindings | `mto.resources.person.*`, `mto.resources.team.*`, `mto.resources.vehicle.*`, `mto.resources.instrument.*` (`app.rabbitmq.resources.routing-keys`; the last since `V23`): nothing else it publishes reaches this queue. Its expiry warnings (`qualification.*`, `vehicle-document.*`, `calibration.*`) are for `mto-notification`: here the shift reads the dates from the snapshot |
| Queue (own) | `mto.maintenance.resources.queue` (durable; classic or quorum, like the master-data one) |
| Dead letter | `mto.maintenance.resources.queue.dlx` → `mto.maintenance.resources.queue.dlq` (the type of its queue) |
| Listener factory | `resourcesRabbitListenerContainerFactory`: the master-data converter, nothing rejected is requeued |

Gated by `app.rabbitmq.enabled` (topology) and `app.rabbitmq.resources.listener-enabled` (consumer,
off in the `test` profile). The defaults are `ResourcesRabbitMqNames`, overridable under
`app.rabbitmq.resources.*` (`ResourcesRabbitProperties`; a blank value is the default).

**Deployment order**: `mto-maintenance` first, which declares the queue and its bindings, then
`mto-resources`, whose outbox publishes with `mandatory=true`: an event that reaches no queue fails and
blocks its aggregate. Then `POST /actuator/republish` on `mto-resources` loads what it already had
(an `updated` is an upsert here).

### Envelope and inbox

The `AsynchronousMessage` of `mto-configuration` with `data` as a `DomainEvent`
(`{entityName, entityId, eventName, values}`), read tolerantly as `IncomingEventMessage` /
`IncomingEvent`, with the headers `sequenceNumber` (the global sequence of the `mto-resources`
outbox), `messageSignature` and `messageSignatureAlgorithm`, verified like the master data's (same
secret and mode). `ResourcesEventConsumer` sends to the DLQ without retries a bad signature, an
envelope without `data`, one whose `origin` is not `mto-resources`, and one without `entityName` or
`eventName`. Then `IdempotentIncomingEventProcessor` → `InboxMessageService` (the same
`inbox_message`, `source_service = mto-resources`, key `operationId`, fallback AMQP `message_id`) →
`DispatchingIncomingEventHandler`, which routes by source and entity to an `IncomingEventHandler`
(two for the same pair stop the startup; an entity without one is logged and ignored). As with the
master data, recording, claiming, the handler and the `PROCESSED` mark share one transaction, and a
failure is recorded after it and rethrown, so the container retries and then dead-letters it. The
`IncomingEvent*` pipeline is not tied to `mto-resources`: another sibling's own events would be one
more handler.

### Handlers

| Entity | Handler | Effect |
|---|---|---|
| `person` (`created`, `updated`, `deactivated`) | `ResourcesPersonHandler` | Upsert `crew_person` by `entityId`: `code`, `fullName`, `username`, `userId` and `userEnabled` (`V30`, its Keycloak user and whether it may log in), `category`, `active`, `qualifications` (`V23`: each reduced to `{code, kind, drivingLicence, expiresOn}`, all of them, also the expired ones) and `unavailable` (`V24`: `[{from, to}]`, its absences without their kind); without one of those keys (`userId`/`userEnabled` count as one), what was stored stays |
| `vehicle` (the same three) | `ResourcesVehicleHandler` | Upsert `fleet_vehicle` by `entityId`: `code`, `name`, `type.{code, name, mobility, category, selfPropelled, portable, seats}`, `towing` (`TOWING` in `type.capabilities`), `operationalStatus`, `available`, `active`, (`V23`) `documents` (each `{kind, reference, expiresOn}`) and `type.requiredDriverQualification` (a qualification code or `null`), and (`V24`) `unavailable` (`[{from, to}]`, its repairs that immobilise it, planned or open, `to` null when open-ended) and `type.capabilities` (the whole list, for the equipment a task type requires); without one of those keys, what was stored stays |
| `instrument` (the same three, `V23`) | `ResourcesInstrumentHandler` | Upsert `maintenance_instrument` by `entityId`: `code`, `name`, `kind`, `serialNumber`, `calibrationExpiresOn`, `active` (`calibratedOn`, `version` and `republished` are not read) |
| `team` (the same three) | `ResourcesTeamHandler` | Only `discipline = MAINTENANCE`; the rest is logged and ignored. Inserts the people it carries (`leader`, `supervisor`, `chiefSupervisor`, `members[]`, each `{personId, code, fullName, username, userId, category}`) that are not there yet, `ON CONFLICT DO NOTHING` and without watermark, so the person's own event then overwrites them whatever its number; adopts the local team of its `code` the first time (`adoptByCode`); upserts the team by `source_entity_id` (`code`, `name`, `active`, leader, supervisor, `chiefSupervisor` (`V24`, for the scope by execution package), `defaultVehicle.id`, `vehicle` = `defaultVehicle.code`, no base); and only if that applied, replaces its `members`, its `executionPackageIds` and (`V30`) its `vehicles` (`[{id, code, main}]`, into `maintenance_team_vehicle`) whole; an event without the key `vehicles` leaves `defaultVehicle` as the only one |

`linemen` (a count), `parentId`, `departmentId` and `version` are not read; a
deactivation is the same upsert with `active: false`. Every write is native SQL in
`CrewPersonRepository`, `FleetVehicleRepository`, `MaintenanceInstrumentRepository` and
`MaintenanceTeamRepository` with the
`sequenceNumber` watermark inside the `WHERE` (applied when nothing is stored, when nothing arrives or
when it is not lower): an older event returns 0 rows and is discarded, and a late team event touches
neither its members nor its packages. **The watermark is the outbox `sequenceNumber`, not
`version`**: changing the head of a supervision republishes every team under it without bumping their
versions, and `mto-resources` locks those rows in id order before publishing, so the sequence follows
the commits. A missing sequence applies and keeps the stored watermark. An `entityId` that is not a
UUID, or a missing `code`, `fullName`, `category` or vehicle `type.mobility`/`type.category`, fails the
handler (retried, then the DLQ), and so does an `expiresOn` or `calibrationExpiresOn` that is not an ISO
date: it is not taken for one that never expires. None of it leaves an Envers revision (`07-auditing.md`).

The qualifications, the documents and the required driver qualification travel inside the row's own
statement (`coalesce(cast(:qualifications as jsonb), crew_person.qualifications)` and the like), so a
late event changes them no more than the rest of the row. Their keys arrived with `V8` of
`mto-resources`, added to its contract without renaming anything; this service reads them tolerantly
(an element without `code` or `kind` is skipped, unknown keys are not stored).

## Published events

Everything this service tells the outside world goes through **one door**,
`DomainEventPublisher.publish(DomainEvent)` (`application/service`), called **inside the business
transaction** that makes the change. The implementation (`infrastructure/messaging/outbox`,
`OutboxDomainEventPublisher`) writes the event into `outbox_message` (`V13`) in that same
transaction, and a relay publishes it afterwards to RabbitMQ, waiting for the broker's confirm: the
event exists if and only if the change it tells was committed, and it survives a broker outage.
With `app.rabbitmq.enabled=false` the publisher is a `NoOpDomainEventPublisher` and nothing is
written (the tests, and an environment without a broker).

### Topology

| | Value |
|---|---|
| Exchange (own) | `mto.maintenance.exchange` (topic, durable; `app.rabbitmq.events.exchange`) |
| Routing key | `mto.maintenance.<entity>.<event>` (`MaintenanceRabbitMqNames`), e.g. `mto.maintenance.order.status-changed` |
| Queue | **none here**: a queue belongs to whoever consumes it. `mto-notification` declares `mto.notification.maintenance.queue` bound to `mto.maintenance.#`, and `mto-resources` declares `mto.resources.maintenance.queue` bound to `mto.maintenance.shift.*` |
| AMQP `message_id` | the id of the `outbox_message` row |
| Headers | `eventType`, `aggregateType` (the entity), `aggregateId`, `sequenceNumber` (global, increasing), `messageSignature`, `messageSignatureAlgorithm`, `traceparent`/`tracestate` |

The signature is computed over the bytes sent with `app.messaging.signature.secret` — **the same
value** as in `mto-configuration` and `mto-notification` (HMAC-SHA256 with a secret, plain SHA-256
without), by `MessagePayloadSignature`, the counterpart of the verifier used on the consuming side.

### Envelope

The same `AsynchronousMessage` as `mto-configuration`, so every source is read alike, with the two
keys the new producers add:

```json
{
  "operationId": "a0000000-0000-4000-8000-000000000002",
  "referenceId": "order-40000000-0000-4000-8000-000000000001",
  "origin": "mto-maintenance",
  "creationDate": "2026-09-29T09:00:00Z",
  "eventType": "MAINTENANCE_ORDER_STATUS_CHANGED",
  "data": {
    "entityName": "order",
    "entityId": "40000000-0000-4000-8000-000000000001",
    "eventName": "status-changed",
    "values": { "code": "MO-000123", "from": "PLANNED", "to": "ASSIGNED", "assignedUser": "mantenimiento.tecnico", "...": "..." }
  },
  "messageHash": "…",
  "actor": { "id": "6f1b1c8e-0000-4000-8000-000000000032", "username": "mantenimiento.responsable", "kind": "PERSON" },
  "correlationId": "8c3b8c1a-1111-4222-8333-444444444444"
}
```

- `data` is a `DomainEvent` (`entityName`, `entityId`, `eventName`, `values`), not a
  `MasterDataChangedEvent`: `status-changed` or `rejected` are not a create, an update or a delete,
  and the event name travels as text so a consumer decides what to do with what it does not know.
- `eventType` is `MAINTENANCE_<ENTITY>_<EVENT>`; the consumer derives the activity type from the
  routing key (`maintenance.<entity>.<event>`).
- `messageHash` is SHA-256 over the JSON of the seven original keys only; `actor` and
  `correlationId` are outside it.
- `actor` is who asked for the operation, classified by this service because only it has the token
  in hand: `PERSON` (the `preferred_username` and `sub` of the token), `SERVICE` (a Keycloak service
  account, named `service-account-<client>`) or `SYSTEM` (nobody authenticated: a scheduled job, a
  master-data message). Read in the thread that writes the outbox (`MessageContextResolver`), the
  only one that still has it.
- `correlationId` is the `X-Correlation-Id` header of the request in course (trimmed, printable
  ASCII, at most 200 characters; anything else counts as absent), else the id of the master-data
  message being processed (`MessagingAuditContext`), else `null` — the same value the Envers
  revision stores, so the activity registered by `mto-notification` joins the revision and the inbox
  row by one key.
- **Keys are only added.** Renaming or removing a key, an entity name, an event name or a routing
  key breaks `mto-notification`; a new key changes the example below in the same commit. `values`
  never carries anything that smells like a secret: `DomainEvent` rejects such keys (`password`,
  `secret`, `token`, `credential`, `otp`, `apiKey`...) at any depth before the event reaches the
  outbox. Null values do travel ("no team" is information).

### Events

One per hook; the values are built in one place, `MaintenanceEvents` (`application/service/impl`),
and every event has a real JSON example in `docs/messaging/examples/` that
`MessagingContractExamplesTest` builds with the real factory and compares with the file
(`MESSAGING_EXAMPLES_WRITE=true ./mvnw test -Dtest=MessagingContractExamplesTest` regenerates them).
`mto-notification` copies those files as its contract fixtures.

| Event (`entity.event`) | When | `values` (besides the common ones) |
|---|---|---|
| `order.created` | `StatusHistoryService.recordOrderChange` with no previous status: every `POST /orders`, including the corrective one an inspection generates | order (`code`, `title`, `type`, `priority`, `status`, asset, location, `plannedDate`, team, `assignedUser`, `originInspectionId`, `originDefectId`, `stockProjectId`) + `comment` |
| `order.status-changed` | every transition (`plan`, `assign`, `start`, `complete`, `cancel`) | order + `from`, `to`, `comment`; with `to = ASSIGNED`, `assignedUser` is whom to notify |
| `order.reassigned` | `assign` on an order `IN_PROGRESS` (team or person change without a transition) | order + `comment` |
| `defect.created` | `recordDefectChange` with no previous status: `POST /defects`, an inline defect at task completion, the defect an inspection generates | defect (`code`, `severity`, `status`, `description`, asset, location, `inspectionCode`, `orderCode`, `foundInTaskId`, `resolvedInShiftCode`, `detectedAt`, `repairPlannedDate`, `resolvedAt`) + `comment` |
| `defect.status-changed` | every transition of a defect (`link`, `resolve`, `close`, `discard`, reopened by a cancelled order...) | defect + `from`, `to`, `comment`. A re-link without a state change stays in the history only |
| `inspection.created` | `POST /inspections` | inspection (`code`, `result`, `inspectionKind`, `inspectionDate`, `inspector`, asset, location, `kp`, `originOrderCode`, `shiftCode`) + `itemCount` |
| `inspection.item-failed` | a checklist item that becomes `DEFECT` (`PATCH/PUT .../items/{id}`); staying `DEFECT` does not fail again | inspection + `itemId`, `itemCode`, `itemLabel`, `itemResult`, `measuredValue`, `valueAfterAdjustment`, `unit`, `minValue`, `maxValue`, `notes` |
| `inspection.defect-created` | `POST /inspections/{id}/defect` (the defect also publishes its own `defect.created`) | inspection + `defectId`, `defectCode`, `severity`, `description` |
| `inspection.corrective-order-created` | `POST /inspections/{id}/corrective-order` (the order also publishes its own `order.created`) | inspection + `orderId`, `orderCode`, `orderType`, `priority`, `defectId`, `defectCode` |
| `shift.started` / `shift.closed` / `shift.cancelled` | `POST /shifts/{id}/start`, `/close` and `/cancel` | shift (`code`, `status`, `shiftDate`, `possessionType`, team, `baseName`, `vehicle`, `trackIds`, `executionPackageId`, kp range, planned and actual instants, `voltageCutoffAt`, `netWorkMinutes`, `parkingPlace`) and its crew and vehicles: `vehicles[]` (`id`, `code`, `parking` `{siteId, trackId, kp, description}` or `null`), `vehicleIds`, `vehicleCodes`, `teamLeaderPersonId`, `teamLeaderUsername` (whom to notify), `supervisorPersonId`, `linemanPersonIds` (sorted), and last (`V23`) `instrumentIds` and `instrumentCodes` (by code). Only ids, codes and the leader's username: `mto-notification` copies `values` whole into its registry |
| `material.rejected` | a material line `mto-stock` said no to (`REJECTED`), on any step | line (`orderCode`, `orderStatus`, `taskId`, `materialId`, `materialCode`, `materialDescription`, `warehouseId`, quantities, `unit`, `stockReservationId`, `stockSyncStatus`, `request`) + `step`, `reason`, `stockErrorCode` (`STK-001` is no stock), `stockHttpStatus` |
| `material.in-doubt` | a reservation or an output sent to `mto-stock` that got no answer (`FAILED` with `stockRequestInDoubt`) | line + `step`, `reason`; `request` says which one (`RESERVATION`/`OUTPUT`) |
| `material.failed` | `mto-stock` did not answer and nothing is in doubt (the request never left, e.g. resolving the project) | line + `step`, `reason` |
| `asset.disabled` | `DELETE /assets/{id}` or `PUT enabled=false`, the first time it is disabled here | asset (`code`, `name`, `type`, location, `sourceService`, `sourceEntityId`, `enabledAtSource`, `disabledLocally`, `preventiveIntervalDays`) |
| `preventive.due-soon` | the daily check (below) | `date`, `horizonDays`, `count`, `overdueCount`, `sampleSize`, `assets[]` (`assetId`, `assetCode`, `assetName`, `assetType`, `trackId`, `executionPackageId`, `lastPreventiveCompletedAt`, `dueAt`, `overdue`) |

The shift events have two consumers. `mto-notification` notifies them, and `mto-resources` moves the
vehicles of the shift (its `MaintenanceShiftEventHandler`, which reads `code`, `trackIds`,
`executionPackageId`, `startKp`, `actualStart`, `actualEnd`, `parkingPlace`, `vehicleIds` and
`vehicles[].parking`): on the track (a road-only one, on the road) at `started`, parked where
`vehicles[].parking` says (else at `parkingPlace`) at `closed`, and the same at `cancelled` of a
shift that had started (`actualStart` set); a shift cancelled before starting moved nothing.
`shift.cancelled`, `parkingPlace` and the crew and vehicle keys arrived with `V20`, and
`instrumentIds`/`instrumentCodes` (the instruments of `mto-resources` taken that night, ordered by
code) with `V23`, all added to the contract at the end without renaming anything; both consumers copy
`shift-started.json`, `shift-closed.json` and `shift-cancelled.json` as fixtures.

The three `material.*` events are published when the line's state changes, not on every attempt: a
retry that fails the same way (the automatic one every 5 minutes while stock is down, or a repeated
`sync`) publishes nothing, and a rejection publishes again only if its reason changes
(`MaterialStockSynchronizer.record`). Each event carries a new `operationId`, so without this the
consumer got one per round.

The aggregate of the outbox is the entity (`order`-`<id>`), so the relay's strict ordering per
aggregate keeps `created` before `status-changed` of the same order even if the first one fails and
is retried. The `entityId` is the UUID of the entity (the date, for `preventive`).

### The daily preventive check

`PreventiveDueSoonService` (`app.events.preventive-due-soon.*`, cron `0 7 6 * * *` by default,
horizon 7 days) runs once a day in one transaction: a PostgreSQL advisory lock bound to the
transaction (`pg_try_advisory_xact_lock`) so that with several instances only one works; the
assets `enabled` whose preventive is due before `now + horizon` or that were never checked (the same
rule as the API filter `preventiveDueBefore`, `preventive_due_at` in `V1`); and **one** event with
the count, the overdue count and a sample of the earliest ones. Its `operationId` is derived from
the date (`UUID.nameUUIDFromBytes("preventive-due-soon:<yyyy-MM-dd>")`), so a second pass the same
day — a restart, an instance that got the lock later — is a duplicate for the consumer's inbox.
Nothing due, nothing published. Off in the tests (`BusinessLayerTest` calls it) and whenever the
broker is off.

### The outbox

A copy of `core/outbox` of `mto-configuration`, wired as `@Bean`s in `configuration/outbox`
(all gone with `app.rabbitmq.enabled=false`):

- `OutboxService.save` writes the row in the business transaction and, on commit, wakes the relay
  (`immediate-dispatch`); the scheduled poll (`publisher-fixed-delay`, 5 s) is the safety net.
- `OutboxRabbitPublisher` sends with `mandatory=true` and **waits for the publisher confirm**
  (`spring.rabbitmq.publisher-confirm-type=correlated`, `publisher-returns=true`): a nack, an
  unroutable return or a timeout is a failure, and without confirms the relay refuses to start.
- Failures retry with exponential backoff and jitter (`max-attempts` 20 covers more than an hour of
  broker outage), then the row is `FAILED` and stays for someone to look at; `POST /actuator/outbox`
  (`ops-write`) redrives them, `GET /actuator/outbox` (`ops-metrics`) shows the counts.
  `app.outbox.enabled=false` stops the relay only (the outbox keeps writing).
- **The relay publishes only what is still its own.** A batch is claimed at once (`IN_PROGRESS`
  with `next_attempt_at = now + claim-visibility-timeout`, which is the claim's token: every claim
  writes a strictly later instant), but each message the broker does not confirm costs
  `confirm-timeout`, so a batch could outlast its visibility and its tail was claimed again and
  published twice, out of order within an aggregate. Before each publish the relay renews the claim
  with a conditional `UPDATE` on that token (`renewClaim`) and does not publish on 0 rows
  (`outbox.claim.lost.total`); rescheduling, failing and releasing carry the same condition, while
  marking as published stays unconditional (a confirmed message is published whoever holds it).
- **The attempt is counted at claim time**, not at failure: a message that kills the relay, or whose
  failure cannot be recorded, also runs out of `max-attempts` and goes `FAILED` in the claim
  transaction, where the metric and `/actuator/outbox` see it and from where the redrive takes it. It
  used to be recovered for ever, holding its aggregate. A `FAILED` row does not hold the next ones.
- **A pass drains.** With the order per aggregate a batch carries one message per aggregate, and one
  batch per pass let N events of an order out one every `publisher-fixed-delay`. A pass now claims
  batches until there is no work, until `app.outbox.pass-time-budget` (`APP_OUTBOX_PASS_TIME_BUDGET`,
  30 s) is spent, or until a batch publishes nothing (the broker is away); at the deadline what was
  claimed and not started is released (`PENDING`, due now, without the attempt it did not make). A pass
  lasts at most `pass-time-budget + confirm-timeout`, on one thread of the scheduling pool.
- **Timeouts that contradict each other stop the startup** (`OutboxProperties.validate()`), naming
  the property: `claim-visibility-timeout` must be at least twice `confirm-timeout` and at least
  `pass-time-budget + confirm-timeout`, and `max-attempts`, `batch-size` and the three durations
  positive. The defaults (5 min, 10 s, 30 s) pass. Not covered, by design: a publish that takes longer
  than the whole visibility after renewing can still be duplicated (delivery is at-least-once and the
  consumers discard by `sequenceNumber`), and expiry is judged with each replica's clock.
- Metrics `outbox.messages.pending`, `outbox.messages.in.progress`, `outbox.messages.failed`,
  `outbox.pending.oldest.age.seconds` (the useful alarm: if it ages, the relay is broken) and
  `outbox.publish.total{result=success|failure}` and `outbox.claim.lost.total` (a claim another relay
  took before this one published: skipped, not duplicated).
- Published rows are purged after `app.outbox.purge.retention` (7 days), in batches.
- The trace context of the operation is stored in the row and restored when publishing, so the
  publication span hangs from the request that caused it and not from the scheduler.

The tests of the relay (`OutboxRelayDataJpaTest`, against a real PostgreSQL), the wiring
(`OutboxWiringTest`) and the pieces (`OutboxRabbitPublisherTest`...) are the ones of
`mto-configuration`, on the same copy.

## Known gaps

- An asset changed by an event leaves no Envers revision (native SQL). `catenary_asset_aud`
  covers the REST path only.
- Orders already created keep the location they copied from the asset; a later kp change of the
  profile is not propagated.
- An asset disabled by a master-data event (`deactivateFromMasterData`, native SQL) publishes no
  `asset.disabled`: the source already tells it, and `mto-notification` hears it from
  `mto-configuration`. Only a disable decided here is an event of this service.
- The state of a task (`maintenance_task`) publishes nothing: the shift report and the order's
  transitions already tell what a crew did.
