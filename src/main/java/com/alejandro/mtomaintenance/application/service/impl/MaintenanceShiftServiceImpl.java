package com.alejandro.mtomaintenance.application.service.impl;

import static com.alejandro.mtomaintenance.application.service.impl.DomainGuard.domain;
import com.alejandro.mtomaintenance.application.dto.asset.CatenaryAssetSummaryResponse;
import com.alejandro.mtomaintenance.application.dto.audit.EntityRevisionResponse;
import com.alejandro.mtomaintenance.application.dto.common.MergePatch;
import com.alejandro.mtomaintenance.application.dto.common.PageResponse;
import com.alejandro.mtomaintenance.application.dto.shift.CancelShiftRequest;
import com.alejandro.mtomaintenance.application.dto.shift.CloseShiftRequest;
import com.alejandro.mtomaintenance.application.dto.shift.MaintenanceShiftRequest;
import com.alejandro.mtomaintenance.application.dto.shift.MaintenanceShiftResponse;
import com.alejandro.mtomaintenance.application.dto.shift.MaintenanceShiftUpdateRequest;
import com.alejandro.mtomaintenance.application.dto.shift.ShiftReportInspectionResponse;
import com.alejandro.mtomaintenance.application.dto.shift.ShiftReportResponse;
import com.alejandro.mtomaintenance.application.dto.shift.ShiftReportRowResponse;
import com.alejandro.mtomaintenance.application.dto.shift.StartShiftRequest;
import com.alejandro.mtomaintenance.application.exception.InvalidTransitionException;
import com.alejandro.mtomaintenance.application.exception.ShiftException;
import com.alejandro.mtomaintenance.application.exception.StaleVersionException;
import com.alejandro.mtomaintenance.application.exception.ValidationException;
import com.alejandro.mtomaintenance.application.mapper.CatenaryAssetMapper;
import com.alejandro.mtomaintenance.application.mapper.MaintenanceShiftMapper;
import com.alejandro.mtomaintenance.application.mapper.PageMapper;
import com.alejandro.mtomaintenance.application.service.DomainEventPublisher;
import com.alejandro.mtomaintenance.application.service.EntityAuditService;
import com.alejandro.mtomaintenance.application.service.MaintenanceCodeGenerator;
import com.alejandro.mtomaintenance.application.service.MaintenanceShiftService;
import com.alejandro.mtomaintenance.domain.model.KilometricRange;
import com.alejandro.mtomaintenance.domain.model.ShiftStateMachine;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetSwitch;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryDefect;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceInspection;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceMaterialUsage;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceShift;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTask;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.PossessionType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.ShiftStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryDefectRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceInspectionRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceMaterialUsageRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceShiftRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceTaskRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.specification.MaintenanceShiftSpecification;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Objects;
import org.springframework.data.domain.Page;
import java.util.stream.Stream;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
class MaintenanceShiftServiceImpl implements MaintenanceShiftService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceShiftServiceImpl.class);

    /** Lo que un PATCH puede vaciar de un turno; fecha, posesion y vias son obligatorias. */
    private static final Set<String> CLEARABLE = Set.of("teamId", "baseName", "vehicle", "plannedStart", "plannedEnd",
            "blockingDisconnectorIds", "earthingPoints", "parkingPlace", "executionPackageId", "startKp", "endKp",
            "personnel", "measurementEquipment", "observations", "vehicleIds", "teamLeaderPersonId", "supervisorPersonId",
            "linemanPersonIds", "instrumentIds");

    private final MaintenanceShiftRepository repository;
    private final MaintenanceTaskRepository taskRepository;
    private final CatenaryDefectRepository defectRepository;
    private final MaintenanceMaterialUsageRepository materialRepository;
    private final MaintenanceInspectionRepository inspectionRepository;
    private final MaintenanceShiftMapper mapper;
    private final CatenaryAssetMapper assetMapper;
    private final MaintenanceLookups lookups;
    private final MaintenanceCodeGenerator codeGenerator;
    private final EntityAuditService auditService;
    private final DomainEventPublisher events;
    private final ShiftCrew crew;
    private final MaintenanceScope scope;

    @Override
    @Transactional
    public MaintenanceShiftResponse create(MaintenanceShiftRequest request) {
        MaintenanceShift shift = MaintenanceShift.builder()
                .code(codeGenerator.nextShiftCode())
                .shiftDate(request.shiftDate())
                .team(request.teamId() == null ? null : lookups.assignableTeam(request.teamId(), null))
                .baseName(request.baseName())
                .vehicle(request.vehicle())
                .possessionType(request.possessionType())
                .plannedStart(request.plannedStart())
                .plannedEnd(request.plannedEnd())
                .blockingDisconnectorIds(disconnectorIds(request.blockingDisconnectorIds()))
                .earthingPoints(request.earthingPoints())
                .parkingPlace(request.parkingPlace())
                .executionPackageId(request.executionPackageId())
                .trackIds(new LinkedHashSet<>(request.trackIds()))
                .startKp(request.startKp())
                .endKp(request.endKp())
                .personnel(request.personnel())
                .measurementEquipment(request.measurementEquipment())
                .observations(request.observations())
                .build();
        if (shift.getTeam() != null) {
            if (shift.getBaseName() == null) {
                shift.setBaseName(shift.getTeam().getBaseName());
            }
            if (shift.getVehicle() == null) {
                shift.setVehicle(shift.getTeam().getVehicle());
            }
        }
        // La dotacion y los vehiculos: los de la peticion y, de un equipo sincronizado, lo que no diga.
        crew.assignOnCreate(shift, request.vehicleIds(), request.teamLeaderPersonId(), request.supervisorPersonId(),
                request.linemanPersonIds());
        // Los instrumentos solo los que diga: un equipo no tiene instrumentos que copiar.
        crew.replaceInstruments(shift, request.instrumentIds());
        validate(shift);
        scope.requireShift(shift);
        crew.check(shift, false);
        MaintenanceShift saved = repository.save(shift);
        LOGGER.info("Shift created: code={}, date={}, tracks={}, possession={}", saved.getCode(), saved.getShiftDate(), saved.getTrackIds(), saved.getPossessionType());
        return response(saved);
    }

    @Override
    @Transactional
    public MaintenanceShiftResponse update(UUID id, MaintenanceShiftUpdateRequest request) {
        return patch(id, MergePatch.of(request));
    }

    @Override
    @Transactional
    public MaintenanceShiftResponse patch(UUID id, MergePatch<MaintenanceShiftUpdateRequest> patch) {
        MaintenanceShift shift = lookups.shift(id);
        scope.requireShift(shift);
        MaintenanceShiftUpdateRequest request = patch.values();
        StaleVersionException.check("Shift " + shift.getCode(), shift.getVersion(), request.version());
        PatchRules.requireClearable(patch, CLEARABLE);
        if (!ShiftStateMachine.allowsUpdate(shift.getStatus())) {
            throw new InvalidTransitionException("Shift " + shift.getCode() + " is " + shift.getStatus() + " and cannot be changed");
        }
        Set<Long> tracksBefore = Set.copyOf(shift.getTrackIds());
        PossessionType possessionBefore = shift.getPossessionType();
        Set<UUID> equipmentBefore = equipmentOf(shift);
        if (request.shiftDate() != null) {
            shift.setShiftDate(request.shiftDate());
        }
        if (patch.clears("teamId")) {
            shift.setTeam(null);
        } else if (request.teamId() != null) {
            shift.setTeam(lookups.assignableTeam(request.teamId(), shift.getTeam()));
        }
        PatchRules.set(patch, "baseName", request.baseName(), shift::setBaseName);
        PatchRules.set(patch, "vehicle", request.vehicle(), shift::setVehicle);
        if (request.possessionType() != null) {
            shift.setPossessionType(request.possessionType());
        }
        PatchRules.set(patch, "plannedStart", request.plannedStart(), shift::setPlannedStart);
        PatchRules.set(patch, "plannedEnd", request.plannedEnd(), shift::setPlannedEnd);
        if (request.blockingDisconnectorIds() != null || patch.clears("blockingDisconnectorIds")) {
            // Se sustituye el conjunto entero: null en un PUT = no tocar; vacio, o null en un PATCH = ninguno abierto.
            Set<UUID> disconnectors = disconnectorIds(request.blockingDisconnectorIds());
            shift.getBlockingDisconnectorIds().retainAll(disconnectors);
            shift.getBlockingDisconnectorIds().addAll(disconnectors);
        }
        PatchRules.set(patch, "earthingPoints", request.earthingPoints(), shift::setEarthingPoints);
        PatchRules.set(patch, "parkingPlace", request.parkingPlace(), shift::setParkingPlace);
        PatchRules.set(patch, "executionPackageId", request.executionPackageId(), shift::setExecutionPackageId);
        if (request.trackIds() != null) {
            if (request.trackIds().isEmpty()) {
                throw new ValidationException("A shift must cover at least one track");
            }
            shift.getTrackIds().clear();
            shift.getTrackIds().addAll(request.trackIds());
        }
        PatchRules.set(patch, "startKp", request.startKp(), shift::setStartKp);
        PatchRules.set(patch, "endKp", request.endKp(), shift::setEndKp);
        PatchRules.set(patch, "personnel", request.personnel(), shift::setPersonnel);
        PatchRules.set(patch, "measurementEquipment", request.measurementEquipment(), shift::setMeasurementEquipment);
        PatchRules.set(patch, "observations", request.observations(), shift::setObservations);
        if (request.vehicleIds() != null || patch.clears("vehicleIds")) {
            crew.replaceVehicles(shift, request.vehicleIds());
        }
        if (request.linemanPersonIds() != null || patch.clears("linemanPersonIds")) {
            crew.replaceLinemen(shift, request.linemanPersonIds());
        }
        if (patch.clears("teamLeaderPersonId")) {
            if (!shift.getLinemen().isEmpty()) {
                throw new ValidationException("Shift " + shift.getCode() + " has its linemen: its team leader is replaced, not emptied");
            }
            crew.setLeader(shift, null);
        } else if (request.teamLeaderPersonId() != null) {
            crew.setLeader(shift, request.teamLeaderPersonId());
        }
        if (patch.clears("supervisorPersonId")) {
            crew.setSupervisor(shift, null);
        } else if (request.supervisorPersonId() != null) {
            crew.setSupervisor(shift, request.supervisorPersonId());
        }
        if (request.instrumentIds() != null || patch.clears("instrumentIds")) {
            crew.replaceInstruments(shift, request.instrumentIds());
        }
        validate(shift);
        // Tambien adonde se lleva: un turno no sale del ambito propio cambiandole el EP o el equipo.
        scope.requireShift(shift);
        crew.check(shift, shift.isInProgress());
        if (!tracksBefore.equals(shift.getTrackIds()) || possessionBefore != shift.getPossessionType()
                || !equipmentBefore.equals(equipmentOf(shift))) {
            requireAssignedTasksStillFit(shift);
        }
        return response(repository.save(shift));
    }

    @Override
    @Transactional(readOnly = true)
    public MaintenanceShiftResponse findById(UUID id) {
        return response(lookups.shift(id));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<MaintenanceShiftResponse> search(LocalDate date, LocalDate dateFrom, LocalDate dateTo, UUID teamId, Collection<Long> trackIds,
                                                         Long executionPackageId, ShiftStatus status, PossessionType possessionType,
                                                         Pageable pageable) {
        LocalDate from = date != null ? date : dateFrom;
        LocalDate to = date != null ? date : dateTo;
        Specification<MaintenanceShift> specification = MaintenanceShiftSpecification.dateBetween(from, to)
                .and(MaintenanceShiftSpecification.teamIdEquals(teamId))
                .and(MaintenanceShiftSpecification.worksOnAnyTrack(trackIds))
                .and(MaintenanceShiftSpecification.executionPackageIdEquals(executionPackageId))
                .and(MaintenanceShiftSpecification.statusEquals(status))
                .and(MaintenanceShiftSpecification.possessionTypeEquals(possessionType));
        // Los seccionadores de toda la pagina en una lectura, no en una por turno.
        Page<MaintenanceShift> page = repository.findAll(specification, pageable);
        Map<UUID, CatenaryAsset> disconnectors = lookups.assets(page.getContent().stream()
                        .flatMap(shift -> shift.getBlockingDisconnectorIds().stream()).collect(Collectors.toSet())).stream()
                .collect(Collectors.toMap(CatenaryAsset::getId, asset -> asset));
        return PageMapper.toPageResponse(page, shift -> mapper.toResponse(shift,
                shift.getBlockingDisconnectorIds().stream().map(disconnectors::get).filter(Objects::nonNull).toList()));
    }

    @Override
    @Transactional
    public MaintenanceShiftResponse start(UUID id, StartShiftRequest request) {
        MaintenanceShift shift = lookups.shift(id);
        scope.requireShift(shift);
        if (!ShiftStateMachine.canStart(shift.getStatus())) {
            throw new InvalidTransitionException("Shift " + shift.getCode() + " is " + shift.getStatus() + " and cannot be started");
        }
        shift.setActualStart(request.actualStart() != null ? request.actualStart() : Instant.now());
        if (request.voltageCutoffAt() != null) {
            shift.setVoltageCutoffAt(request.voltageCutoffAt());
        }
        // Para iniciarlo, la dotacion entera, la lleve o no: un jefe y de 2 a 6 linemen, sus vehiculos
        // disponibles, nada caducado y un conductor habilitado distinto por cada vehiculo que lo exige.
        crew.checkToStart(shift);
        shift.setStatus(ShiftStatus.IN_PROGRESS);
        LOGGER.info("Shift {} started at {}", shift.getCode(), shift.getActualStart());
        MaintenanceShift saved = repository.save(shift);
        events.publish(MaintenanceEvents.shiftStarted(saved));
        return response(saved);
    }

    @Override
    @Transactional
    public MaintenanceShiftResponse close(UUID id, CloseShiftRequest request) {
        MaintenanceShift shift = lookups.shift(id);
        scope.requireShift(shift);
        if (!ShiftStateMachine.canClose(shift.getStatus())) {
            throw new InvalidTransitionException("Shift " + shift.getCode() + " is " + shift.getStatus() + " and cannot be closed");
        }
        Instant end = request.actualEnd() != null ? request.actualEnd() : Instant.now();
        if (shift.getActualStart() == null || end.isBefore(shift.getActualStart())) {
            throw new ValidationException("actualEnd must be after the actual start of the shift");
        }
        Instant cutoff = request.voltageCutoffAt() != null ? request.voltageCutoffAt() : shift.getVoltageCutoffAt();
        if (cutoff != null && cutoff.isAfter(end)) {
            // Sin esto el tiempo neto salia negativo y lo rechazaba @PositiveOrZero al confirmar, con un 500.
            throw new ValidationException("voltageCutoffAt must not be after the actual end of the shift");
        }
        shift.setVoltageCutoffAt(cutoff);
        shift.setActualEnd(end);
        // Tiempo neto: desde el corte de tension (o el inicio real si no consta) hasta el final.
        Instant workStart = shift.getVoltageCutoffAt() != null && !shift.getVoltageCutoffAt().isBefore(shift.getActualStart())
                ? shift.getVoltageCutoffAt() : shift.getActualStart();
        shift.setNetWorkMinutes(request.netWorkMinutes() != null
                ? request.netWorkMinutes()
                : (int) Duration.between(workStart, end).toMinutes());
        if (request.observations() != null) {
            shift.setObservations(request.observations());
        }
        crew.park(shift, request.parkings());

        // Lo que no se termino en este turno vuelve a la cola de la orden, sin cancelarlo.
        releaseOpenTasks(shift);
        shift.setStatus(ShiftStatus.CLOSED);
        LOGGER.info("Shift {} closed: net minutes={}", shift.getCode(), shift.getNetWorkMinutes());
        MaintenanceShift saved = repository.save(shift);
        events.publish(MaintenanceEvents.shiftClosed(saved));
        return response(saved);
    }

    @Override
    @Transactional
    public MaintenanceShiftResponse cancel(UUID id, CancelShiftRequest request) {
        MaintenanceShift shift = lookups.shift(id);
        scope.requireShift(shift);
        if (!ShiftStateMachine.canCancel(shift.getStatus())) {
            throw new InvalidTransitionException("Shift " + shift.getCode() + " is " + shift.getStatus() + " and cannot be cancelled");
        }
        releaseOpenTasks(shift);
        shift.setObservations(shift.getObservations() == null ? "Cancelled: " + request.reason() : shift.getObservations() + "\nCancelled: " + request.reason());
        shift.setStatus(ShiftStatus.CANCELLED);
        MaintenanceShift saved = repository.save(shift);
        // mto-resources devuelve a su sitio los vehiculos de un turno cancelado que llego a empezar.
        events.publish(MaintenanceEvents.shiftCancelled(saved));
        return response(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public ShiftReportResponse report(UUID id) {
        MaintenanceShift shift = lookups.shift(id);
        List<MaintenanceTask> tasks = taskRepository.findByShiftIdOrderBySequenceAsc(id).stream()
                .sorted(Comparator
                        .comparing((MaintenanceTask task) -> task.getAsset() == null ? BigDecimal.ZERO : nvl(task.getAsset().getStartKp()))
                        .thenComparing(MaintenanceTask::getSequence))
                .toList();
        List<UUID> taskIds = tasks.stream().map(MaintenanceTask::getId).toList();
        Map<UUID, List<CatenaryDefect>> defectsByTask = taskIds.isEmpty() ? Map.of()
                : defectRepository.findByFoundInTaskIdIn(taskIds).stream().collect(Collectors.groupingBy(defect -> defect.getFoundInTask().getId()));
        Map<UUID, List<MaintenanceMaterialUsage>> materialsByTask = taskIds.isEmpty() ? Map.of()
                : materialRepository.findByTaskIdIn(taskIds).stream().collect(Collectors.groupingBy(usage -> usage.getTask().getId()));

        List<ShiftReportRowResponse> rows = new java.util.ArrayList<>();
        int number = 0;
        for (MaintenanceTask task : tasks) {
            CatenaryAsset asset = task.getAsset();
            List<CatenaryDefect> defects = defectsByTask.getOrDefault(task.getId(), List.of());
            CatenaryDefect pending = defects.stream()
                    .filter(defect -> defect.getStatus() == DefectStatus.OPEN || defect.getStatus() == DefectStatus.IN_PROGRESS)
                    .findFirst().orElse(null);
            rows.add(new ShiftReportRowResponse(
                    ++number,
                    task.getId(),
                    task.getOrder().getCode(),
                    task.getOrder().getExecutionPackageId(),
                    asset != null && asset.getTrackId() != null ? asset.getTrackId() : task.getOrder().getTrackId(),
                    asset == null ? null : asset.getCode(),
                    asset == null ? null : asset.getName(),
                    asset == null ? null : asset.getStartKp(),
                    asset == null ? null : asset.getSectioning(),
                    switchesOf(asset),
                    task.getTaskTypes().stream().sorted(Comparator.comparing(MaintenanceTaskType::getOrderIndex)).map(MaintenanceTaskType::getCode).toList(),
                    task.getNotes(),
                    task.getDefectsFound(),
                    materialsByTask.getOrDefault(task.getId(), List.of()).stream()
                            .map(usage -> usage.getConsumedQuantity() + " " + usage.getUnit() + " " + usage.getMaterialCode())
                            .toList(),
                    task.getStartedAt(),
                    task.getCompletedAt(),
                    task.getStatus(),
                    task.getStatus() == MaintenanceTaskStatus.COMPLETED && pending == null,
                    pending == null ? null : pending.getRepairPlannedDate(),
                    task.getPhotoRefs()
            ));
        }
        int completed = (int) tasks.stream().filter(task -> task.getStatus() == MaintenanceTaskStatus.COMPLETED).count();
        int pendingTasks = (int) tasks.stream().filter(MaintenanceTask::isOpen).count();
        int defectsFound = defectsByTask.values().stream().mapToInt(List::size).sum();
        int defectsResolved = (int) defectRepository.countByResolvedInShiftId(id);
        int profilesReviewed = (int) profileAssets(tasks, MaintenanceTaskStatus.COMPLETED).count();
        List<ShiftReportInspectionResponse> inspections = inspectionRepository.findByShiftIdOrderByInspectionDateAscCodeAsc(id).stream()
                .map(MaintenanceShiftServiceImpl::reportLine)
                .toList();
        return new ShiftReportResponse(response(shift), completed, pendingTasks, profilesReviewed, defectsFound, defectsResolved, rows,
                inspections.size(), inspections);
    }

    /** Una inspeccion del turno en su parte: lo que se miro, donde, que salio y que abrio. */
    private static ShiftReportInspectionResponse reportLine(MaintenanceInspection inspection) {
        CatenaryAsset asset = inspection.getAsset();
        return new ShiftReportInspectionResponse(
                inspection.getId(),
                inspection.getCode(),
                inspection.getInspectionDate(),
                asset.getCode(),
                asset.getName(),
                asset.getType(),
                inspection.getTrackId() != null ? inspection.getTrackId() : asset.getTrackId(),
                inspection.getKp() != null ? inspection.getKp() : asset.getStartKp(),
                inspection.getInspectionKind(),
                inspection.getResult(),
                inspection.getInspector(),
                inspection.getDetectedDefects(),
                inspection.getGeneratedDefect() == null ? null : inspection.getGeneratedDefect().getCode(),
                inspection.getGeneratedOrder() == null ? null : inspection.getGeneratedOrder().getCode());
    }

    @Override
    @Transactional(readOnly = true)
    public List<CatenaryAssetSummaryResponse> profiles(UUID id, MaintenanceTaskStatus status) {
        lookups.shift(id);
        return profileAssets(taskRepository.findByShiftIdOrderBySequenceAsc(id), status == null ? MaintenanceTaskStatus.COMPLETED : status)
                .map(assetMapper::toSummary)
                .toList();
    }

    /**
     * Las agujas del activo, ya formateadas como las escribe el plano: {@code W31 1:9}.
     *
     * <p>Solo las lleva un aislador de seccion; en el resto de filas del parte sale vacia. Es lo que
     * el equipo necesita para plantarse en el sitio de noche: sobre que aguja esta el aislador y con
     * que tangente.
     *
     * <p>Una aguja fuera de servicio sale igual, con la marca detras: quitarla del parte dejaria al
     * equipo delante de una aguja que el plano tiene y la hoja no, que es peor que verla marcada.
     * En ingles como el resto de la cabecera del parte (ver {@code ReportLayouts}).
     */
    private static List<String> switchesOf(CatenaryAsset asset) {
        if (asset == null || asset.getSwitches() == null) {
            return List.of();
        }

        return asset.getSwitches().stream()
                .map(MaintenanceShiftServiceImpl::format)
                .toList();
    }

    private static String format(CatenaryAssetSwitch sectionInsulatorSwitch) {
        String rate = sectionInsulatorSwitch.turnoutRate();
        String text = rate == null
                ? sectionInsulatorSwitch.getCode()
                : sectionInsulatorSwitch.getCode() + " " + rate;

        return Boolean.FALSE.equals(sectionInsulatorSwitch.getEnabled()) ? text + " (out of service)" : text;
    }

    /** Perfiles de las tareas en un estado, por kp y sin repetir (dos tareas sobre el mismo perfil cuentan una vez). */
    private static Stream<CatenaryAsset> profileAssets(List<MaintenanceTask> tasks, MaintenanceTaskStatus status) {
        return tasks.stream()
                .filter(task -> task.getStatus() == status)
                .map(MaintenanceTask::getAsset)
                .filter(asset -> asset != null && asset.getType() == CatenaryAssetType.PROFILE)
                .collect(Collectors.toMap(CatenaryAsset::getId, asset -> asset, (first, second) -> first, LinkedHashMap::new))
                .values().stream()
                .sorted(Comparator.comparing((CatenaryAsset asset) -> nvl(asset.getStartKp())).thenComparing(CatenaryAsset::getCode));
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<EntityRevisionResponse<MaintenanceShiftResponse>> findRevisions(UUID id, Pageable pageable) {
        return auditService.findRevisions(MaintenanceShift.class, id, this::response, pageable);
    }

    private void releaseOpenTasks(MaintenanceShift shift) {
        for (MaintenanceTask task : taskRepository.findByShiftIdAndStatusIn(shift.getId(), EnumSet.of(MaintenanceTaskStatus.PENDING, MaintenanceTaskStatus.IN_PROGRESS))) {
            task.returnToOrder();
            taskRepository.save(task);
        }
    }

    /**
     * La respuesta de un turno, con sus seccionadores de bloqueo como estan ahora. El turno guarda sus
     * ids; tambien el de una revision de su historial, que asi enseña los que tenia entonces aunque el
     * activo no tenga revisiones propias (lo normal: llega por datos maestros).
     */
    private MaintenanceShiftResponse response(MaintenanceShift shift) {
        return mapper.toResponse(shift, lookups.assets(shift.getBlockingDisconnectorIds()));
    }

    /** Exige que todos los ids sean de seccionadores y los devuelve, sin nulos. */
    private Set<UUID> disconnectorIds(Set<UUID> ids) {
        Set<UUID> resolved = new LinkedHashSet<>();
        if (ids == null) {
            return resolved;
        }
        for (UUID id : ids) {
            if (id == null) {
                continue;
            }
            CatenaryAsset asset = lookups.asset(id);
            if (asset.getType() != CatenaryAssetType.DISCONNECTOR) {
                throw new ValidationException("Asset " + asset.getCode() + " is not a disconnector");
            }
            resolved.add(asset.getId());
        }
        return resolved;
    }

    /**
     * Las reglas de asignar una tarea a un turno (su via, la posesion que pide) valen tambien al
     * cambiar el turno con tareas ya asignadas. Sin esto, quitarle una via o pasarlo a posesion
     * parcial dejaba tareas que no se podian completar en el, y el equipo se enteraba de noche.
     */
    /** Los vehiculos y los instrumentos del turno: si cambian, el equipo que exige una tarea asignada puede faltar. */
    private static Set<UUID> equipmentOf(MaintenanceShift shift) {
        Set<UUID> ids = new java.util.HashSet<>();
        shift.getVehicles().forEach(vehicle -> ids.add(vehicle.getVehicle().getId()));
        shift.getInstruments().forEach(instrument -> ids.add(instrument.getId()));
        return ids;
    }

    private void requireAssignedTasksStillFit(MaintenanceShift shift) {
        for (MaintenanceTask task : taskRepository.findByShiftIdAndStatusIn(shift.getId(),
                EnumSet.of(MaintenanceTaskStatus.PENDING, MaintenanceTaskStatus.IN_PROGRESS))) {
            try {
                ShiftRules.requireSameTrack(shift, task);
                ShiftRules.requireCompatiblePossession(shift, task);
                ShiftRules.requireEquipment(shift, task);
            } catch (ShiftException doesNotFit) {
                throw new ShiftException("Task " + task.getSequence() + " of order " + task.getOrder().getCode()
                        + " is assigned to shift " + shift.getCode() + " and would no longer fit: " + doesNotFit.getMessage()
                        + ". Take it out of the shift first (POST /shifts/{id}/tasks/{taskId}/unassign)");
            }
        }
    }

    private static void validate(MaintenanceShift shift) {
        if (shift.getStartKp() != null && shift.getEndKp() != null) {
            domain(() -> new KilometricRange(shift.getStartKp(), shift.getEndKp()));
        }
        if (shift.getPlannedStart() != null && shift.getPlannedEnd() != null && !shift.getPlannedStart().isBefore(shift.getPlannedEnd())) {
            throw new ValidationException("plannedStart must be before plannedEnd");
        }
    }

    private static BigDecimal nvl(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
