# 05 · Development roadmap

## Done

- Schema, seeds and Envers tables (`V1`–`V4`).
- Assets synchronized from `mto-configuration` (profile, disconnector, section insulator, track
  deletion) through the idempotent inbox with sequence watermark.
- Orders with the full state machine, status history, workload estimate.
- Preventive tasks profile by profile (`tasks/generate`), task types catalogue, check items for
  diagnostic tasks, inline defects at task completion.
- Shifts with possession rules, daily report, net work minutes.
- Inspections with templates, defect and corrective order creation (idempotent).
- Defects with their own lifecycle and history.
- Materials reserved/consumed/released in `mto-stock` with circuit breaker and manual `sync`.
- Progress and monthly reports.
- Export of the three reports to Excel and PDF on the same endpoints (`?format=json|xlsx|pdf`), the
  format the client receives.
- Keycloak partials, Docker image, CI, gateway route, platform compose.
- Own events for `mto-notification` through an outbox (`V13`): orders, defects, inspections,
  shifts, material lines, assets disabled here and the daily `preventive.due-soon`, with the
  actor and the correlation of the request (`06-messaging.md`).
- Teams, crews and vehicles of `mto-resources` (`V19`, `V20`): its people, teams and vehicles
  consumed through the inbox (`mto.maintenance.resources.queue`), local teams adopted by code and
  read-only once synchronized (`TEA-001`), the crew and the vehicles of each shift with the
  `CrewComposition` and `ShiftCrew` rules, where each vehicle was left at close, the crew in the
  shift events and report, and `shift.cancelled`.
- Virtual threads and background operations (`V21`): Tomcat, `@Scheduled` and the listeners on
  virtual threads with the Hikari pool as the limit, `BudgetedOperations` with a deployment-wide cap
  (`OPS-429`), `Prefer: respond-async` on `tasks/generate` (202, `GET /operations/{id}`), and the
  generation of a package waiting for its turn in the instance without holding a connection
  (`GenerationLocks`), behind the advisory lock between instances.
- Order transitions talk to `mto-stock` for all their lines at once, on virtual threads, under one
  deadline; a line cut by it is `FAILED` and retried right after commit.
- Qualifications and expiries (`V23`): the qualifications of the people, the documents of the
  vehicles and the instruments of `mto-resources` in the snapshots; nothing expired at the shift's
  date gets into a shift (`ShiftQualifications`, 409 `SHF-001`), each self-propelled vehicle starts
  with a different qualified driver, and the instruments of a shift (`instrumentIds`, `MSI-404`) in
  its events and in the `Instruments` appendix of its report. An instrument, like a person or a
  vehicle, works in one open shift a night.
- Availability, scope and task equipment (`V24`):
  - **Availability and rest**: the `unavailable` periods that `mto-resources` publishes for every person
    and vehicle (absences, repairs that immobilise) are kept in `crew_person` and `fleet_vehicle`, and
    nobody and nothing unavailable at the `shiftDate` gets into a shift (`ShiftAvailability`). Between
    two nights of the leader or a lineman there are at least `app.shifts.minimum-rest` (12 h). Both are
    409 `SHF-001`.
  - **Scope by execution package**: whoever writes orders, tasks, material lines, shifts, inspections,
    defects or assets writes only in the packages of the synchronized teams they lead, supervise,
    chief-supervise or ride in (`MaintenanceScope`, 403 `SCP-403`; `chief_supervisor_person_id` on the
    team). Reading is never limited; the chiefs of maintenance and construction, the project manager, a
    user without a record and `app.scope.enabled=false` have no limit.
  - **Equipment of a task type**: `PATCH /task-types/{code}` (`maintenance-supervise`) says whether it
    needs an `INSULATED_PLATFORM` or `EARTHING`, and such a task is assigned, started and completed only
    in a shift that carries it (`fleet_vehicle.capabilities`, an earthing pole of the shift;
    `ShiftRules.requireEquipment`, 409 `SHF-001`). None is seeded.
- Inspection templates through the API (`V28`): `POST /inspection-templates` creates the next version
  of an asset type's checklist with its whole item list, born active and replacing the active one;
  `PATCH /inspection-templates/{id}` renames a version, goes back to it or deactivates it. A version
  never changes its items, at most one is active per asset type (a partial unique index), and it is a
  supervisor's job (`maintenance-supervise` on top of `maintenance-write`).
- Dashboard and map (`V31`): `GET /reports/dashboard` and `GET /reports/map`, the progress of the
  maintenance and the defects of a period by package, track and asset type, on the screen and as a PDF
  and a workbook with charts. The names of the packages, tracks and stations and the physical order of
  the profiles are read from their events; what was there before gets them with a republication of
  `mto-configuration`.

## Next

- Photo storage (`photoRefs` are references today; an object store and upload endpoint are missing).
- Automatic preventive planning: create the preventive order of a section when
  `nextPreventiveDueAt` approaches (today the daily `preventive.due-soon` event only tells it).
- Revisions of `mto-configuration` snapshots: the `sectioning` and kp of a profile are refreshed on
  each event, but an order already created keeps the location it copied.
