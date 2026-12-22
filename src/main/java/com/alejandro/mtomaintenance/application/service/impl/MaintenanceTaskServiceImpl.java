package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.common.MergePatch;
import com.alejandro.mtomaintenance.application.dto.inspection.CheckItemUpdateRequest;
import com.alejandro.mtomaintenance.application.dto.task.CancelTaskRequest;
import com.alejandro.mtomaintenance.application.dto.task.CompleteTaskRequest;
import com.alejandro.mtomaintenance.application.dto.task.GeneratePreventiveTasksRequest;
import com.alejandro.mtomaintenance.application.dto.task.GeneratePreventiveTasksResponse;
import com.alejandro.mtomaintenance.application.dto.task.GenerationOutcome;
import com.alejandro.mtomaintenance.application.dto.task.GenerationPreviewLine;
import com.alejandro.mtomaintenance.application.dto.task.InlineDefectRequest;
import com.alejandro.mtomaintenance.application.dto.task.MaintenanceTaskRequest;
import com.alejandro.mtomaintenance.application.dto.task.MaintenanceTaskResponse;
import com.alejandro.mtomaintenance.application.dto.task.MaintenanceTaskUpdateRequest;
import com.alejandro.mtomaintenance.application.dto.task.StartTaskRequest;
import com.alejandro.mtomaintenance.application.dto.task.TaskMaterialRequest;
import com.alejandro.mtomaintenance.application.exception.InvalidTransitionException;
import com.alejandro.mtomaintenance.application.exception.NotFoundException;
import com.alejandro.mtomaintenance.application.exception.StaleVersionException;
import com.alejandro.mtomaintenance.application.exception.ValidationException;
import com.alejandro.mtomaintenance.application.mapper.MaintenanceTaskMapper;
import com.alejandro.mtomaintenance.application.service.MaintenanceCodeGenerator;
import com.alejandro.mtomaintenance.application.service.MaintenanceTaskService;
import com.alejandro.mtomaintenance.application.service.StatusHistoryService;
import com.alejandro.mtomaintenance.application.service.WorkloadEstimator;
import com.alejandro.mtomaintenance.domain.model.ShiftStateMachine;
import com.alejandro.mtomaintenance.domain.model.WorkloadEstimate;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.AbstractChecklistItem;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryDefect;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.InspectionTemplate;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceMaterialUsage;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrder;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceShift;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTask;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskCheckItem;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskType;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryAssetRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryDefectRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceTaskRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class MaintenanceTaskServiceImpl implements MaintenanceTaskService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceTaskServiceImpl.class);

    /** Lo que un PATCH puede vaciar de una tarea; la descripcion es obligatoria. */
    private static final Set<String> CLEARABLE = Set.of("assignedUser", "taskTypeCodes", "notes", "defectsFound", "photoRefs");

    /** El cerrojo de todas las generaciones: compartido por las de un EP, exclusivo para la de una orden sin EP. */
    static final long ANY_PACKAGE_LOCK = AdvisoryLockKeys.of("mto-maintenance:generate-tasks:any-package");

    /** Lo que se hace en cada perfil de via principal: grupos 1, 2 y 4 del plan. */
    static final List<String> DEFAULT_PREVENTIVE_TASK_TYPES =
            List.of("RG-01", "RG-05", "RG-08", "RG-10", "RG-11", "RG-12", "RG-13", "RP-08");

    /**
     * Lo que se hace en cada aislador de seccion sin agujas (uno {@code IN_TRACK}, en medio de una via):
     * RG-03 y RP-02 del plan, la revision general y la particular del aislador. Piden posesion total,
     * asi que sus tareas esperan a un turno FULL (el fin de semana), como el resto del grupo 3.
     */
    static final List<String> DEFAULT_INSULATOR_TASK_TYPES = List.of("RG-03", "RP-02");

    /**
     * Lo que se hace en un aislador con agujas, que son la mayoria: lo de cualquier aislador y RG-04 y
     * RP-03, la revision general y la particular de sus agujas, porque se revisan con el. Tambien piden
     * posesion total.
     */
    static final List<String> DEFAULT_INSULATOR_WITH_SWITCHES_TASK_TYPES = List.of("RG-03", "RG-04", "RP-02", "RP-03");

    /**
     * Lo que se hace en cada seccionador: RP-07 del plan (Catenary isolators: el seccionador mismo,
     * cuchillas, mordazas, alineacion y dos maniobras). Pide posesion total. Es todo lo de uno manual o
     * sin dato de su accionamiento.
     */
    static final List<String> DEFAULT_DISCONNECTOR_TASK_TYPES = List.of("RP-07");

    /** Uno con motor lleva ademas RP-06, la prueba de su accionamiento a distancia. Tambien total. */
    static final List<String> DEFAULT_MOTOR_DISCONNECTOR_TASK_TYPES = List.of("RP-06", "RP-07");

    /**
     * Lo que se suma en una autovalvula: RG-06 (Catenary automatic valves). Que lo es lo dice su funcion
     * en el plano, {@link #SURGE_ARRESTER_FUNCTION}.
     */
    static final String SURGE_ARRESTER_TASK_TYPE = "RG-06";

    /** El codigo de la LOV DisconnectorFunction de mto-configuration para una autovalvula (Surge A). */
    static final String SURGE_ARRESTER_FUNCTION = "SurgeA";

    private final MaintenanceTaskRepository repository;
    private final CatenaryAssetRepository assetRepository;
    private final CatenaryDefectRepository defectRepository;
    private final MaintenanceTaskMapper mapper;
    private final MaintenanceLookups lookups;
    private final MaintenanceCodeGenerator codeGenerator;
    private final StatusHistoryService history;
    private final WorkloadEstimator workloadEstimator;
    private final MaterialLineFactory lineFactory;
    private final MaterialStockSynchronizer stock;
    private final PreventiveTaskSelector selector;
    /** Las transacciones de la generacion, a mano: se abren ya con el turno de {@link #generationLocks}. */
    private final TransactionOperations transactions;
    /** La fila de las generaciones de un EP en esta instancia, sin conexion; entre instancias, el cerrojo de aviso. */
    private final GenerationLocks generationLocks;
    private final MaintenanceScope scope;

    @Override
    @Transactional(readOnly = true)
    public List<MaintenanceTaskResponse> findByOrder(UUID orderId) {
        lookups.order(orderId);
        return repository.findByOrderIdOrderBySequenceAsc(orderId).stream().map(mapper::toResponse).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public MaintenanceTaskResponse findById(UUID orderId, UUID taskId) {
        return mapper.toResponse(task(orderId, taskId));
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse create(UUID orderId, MaintenanceTaskRequest request) {
        MaintenanceOrder order = lookups.order(orderId);
        scope.requireOrder(order);
        requireAcceptsTasks(order);
        lockGeneration(order);
        CatenaryAsset asset = request.assetId() == null ? null : lookups.enabledAsset(request.assetId());
        if (asset != null) {
            requireFitsTheOrder(order, asset);
        }

        MaintenanceTask task = MaintenanceTask.builder()
                .order(order)
                .sequence(repository.findMaxSequence(orderId) + 1)
                .description(request.description().trim())
                .assignedUser(givenUser(request.assignedUser(), null))
                .asset(asset)
                .taskTypes(lookups.taskTypes(request.taskTypeCodes()))
                .build();
        if (asset != null && (Boolean.TRUE.equals(request.withChecklist()) || task.isDiagnostic())) {
            attachChecklist(task, asset);
        }
        MaintenanceTask saved = repository.save(task);
        order.getTasks().add(saved);
        return mapper.toResponse(saved);
    }

    /**
     * La persona que se da expresamente a una tarea, al crearla o al modificarla: el usuario de una persona
     * activa de mto-resources, como la de una orden (400 si no). La que la tarea ya tenia, o una en blanco, no
     * es una eleccion y pasa como viene. Quien inicia una tarea ({@code start}) no pasa por aqui: es quien la
     * hizo, y lo dice mto-field.
     */
    private String givenUser(String given, String current) {
        if (given == null || given.isBlank() || given.equals(current)) {
            return given;
        }
        return lookups.assignableUser(given);
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse update(UUID orderId, UUID taskId, MaintenanceTaskUpdateRequest request) {
        return patch(orderId, taskId, MergePatch.of(request));
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse patch(UUID orderId, UUID taskId, MergePatch<MaintenanceTaskUpdateRequest> patch) {
        MaintenanceTask task = writableTask(orderId, taskId);
        MaintenanceTaskUpdateRequest request = patch.values();
        StaleVersionException.check("Task " + task.getSequence() + " of order " + task.getOrder().getCode(), task.getVersion(), request.version());
        PatchRules.requireClearable(patch, CLEARABLE);
        if (!task.isOpen()) {
            throw new InvalidTransitionException("Task " + task.getSequence() + " of order " + task.getOrder().getCode()
                    + " is " + task.getStatus() + " and cannot be changed");
        }
        if (request.description() != null) {
            task.setDescription(PatchRules.requireText(request.description(), "description"));
        }
        PatchRules.set(patch, "assignedUser", givenUser(request.assignedUser(), task.getAssignedUser()), task::setAssignedUser);
        if (request.taskTypeCodes() != null || patch.clears("taskTypeCodes")) {
            task.getTaskTypes().clear();
            if (request.taskTypeCodes() != null) {
                task.getTaskTypes().addAll(lookups.taskTypes(request.taskTypeCodes()));
            }
        }
        PatchRules.set(patch, "notes", request.notes(), task::setNotes);
        PatchRules.set(patch, "defectsFound", request.defectsFound(), task::setDefectsFound);
        if (request.photoRefs() != null || patch.clears("photoRefs")) {
            task.setPhotoRefs(request.photoRefs() == null ? new ArrayList<>() : new ArrayList<>(request.photoRefs()));
        }
        return mapper.toResponse(repository.save(task));
    }

    /**
     * Sin {@code @Transactional} a proposito: la transaccion se abre aqui, despues de esperar el turno.
     * Dos generaciones del mismo EP (o de la misma orden sin EP) hacen fila en dos cerrojos:
     * <ul>
     *   <li>el local, {@link GenerationLocks}: en esta instancia la que espera lo hace antes de abrir su
     *   transaccion, sin una conexion de Hikari cogida, y abre la suya cuando la anterior ya ha hecho
     *   commit, asi que lee la orden como la dejo;</li>
     *   <li>el de aviso de PostgreSQL, dentro de la transaccion ({@link #lockGeneration}): la seguridad
     *   entre instancias, que el local no ve. En esta instancia ya esta libre cuando se pide.</li>
     * </ul>
     * Previsualizar no escribe y no hace fila: ni un cerrojo ni otro.
     */
    @Override
    public GeneratePreventiveTasksResponse generatePreventiveTasks(UUID orderId, GeneratePreventiveTasksRequest request) {
        if (request.previewOnly()) {
            return transactions.execute(status -> generate(orderId, request));
        }
        return generationLocks.withLock(generationScope(orderId), () -> transactions.execute(status -> generate(orderId, request)));
    }

    /**
     * Antes de esperar el turno, y antes de encolar una operacion de fondo con {@code respond-async}: lo
     * que ya se puede decir de la orden (su tipo, su estado y el ambito de quien escribe) se dice aqui, con
     * su 409 o su 403, en vez de ocupar un turno o un hueco de {@code app.operations.max-active} para
     * acabar FAILED. Dentro de la transaccion se vuelve a mirar: puede haber cambiado mientras esperaba.
     */
    @Override
    @Transactional(readOnly = true)
    public String generationScope(UUID orderId) {
        MaintenanceOrder order = lookups.order(orderId);
        requireGenerates(order);
        scope.requireOrder(order);
        return generationScope(order);
    }

    private static void requireGenerates(MaintenanceOrder order) {
        if (order.getType() != MaintenanceOrderType.PREVENTIVE) {
            throw new InvalidTransitionException("Only preventive orders generate profile tasks; " + order.getCode() + " is " + order.getType());
        }
        if (order.getStatus() != MaintenanceOrderStatus.DRAFT && order.getStatus() != MaintenanceOrderStatus.PLANNED) {
            throw new InvalidTransitionException("Order " + order.getCode() + " is " + order.getStatus() + "; tasks are generated in DRAFT or PLANNED");
        }
    }

    /** La generacion (o su previsualizacion), dentro de su transaccion. */
    private GeneratePreventiveTasksResponse generate(UUID orderId, GeneratePreventiveTasksRequest request) {
        MaintenanceOrder order = lookups.order(orderId);
        requireGenerates(order);
        boolean dryRun = request.previewOnly();
        if (!dryRun) {
            scope.requireOrder(order);
        }
        // Antes de mirar que esta libre: dos generaciones a la vez en el mismo EP darian el mismo activo
        // por libre. En esta instancia ya hicieron fila en GenerationLocks y el cerrojo esta libre; si lo
        // tiene otra instancia, se espera aqui. Previsualizar no escribe y no hace fila.
        if (!dryRun) {
            lockGeneration(order);
        }
        PreventiveTaskSelector.Plan plan = selector.select(order, request);
        if (!dryRun && lockAssetsWithoutPackage(order, plan.candidates().stream().map(PreventiveTaskSelector.Candidate::asset).toList())) {
            plan = selector.select(order, request);
        }

        int sequence = repository.findMaxSequence(orderId);
        List<MaintenanceTask> planned = new ArrayList<>();
        Map<CatenaryAssetType, Integer> createdByAssetType = new EnumMap<>(CatenaryAssetType.class);
        plan.assetTypes().forEach(type -> createdByAssetType.put(type, 0));
        List<GenerationPreviewLine> lines = new ArrayList<>();
        for (PreventiveTaskSelector.Candidate candidate : plan.candidates()) {
            CatenaryAsset asset = candidate.asset();
            if (dryRun) {
                lines.add(previewLine(candidate));
            }
            if (!candidate.isCreated()) {
                continue;
            }
            createdByAssetType.merge(asset.getType(), 1, Integer::sum);
            MaintenanceTask task = MaintenanceTask.builder()
                    .order(dryRun ? null : order)
                    .sequence(++sequence)
                    .description(describe(asset))
                    .asset(asset)
                    .taskTypes(new LinkedHashSet<>(candidate.taskTypes()))
                    .build();
            if (dryRun) {
                planned.add(task);
                continue;
            }
            if (candidate.withChecklist() || task.isDiagnostic()) {
                attachChecklist(task, asset);
            }
            order.getTasks().add(repository.save(task));
        }

        int skippedAssets = count(plan, GenerationOutcome.ALREADY_IN_ORDER, null);
        int skippedProfiles = count(plan, GenerationOutcome.ALREADY_IN_ORDER, CatenaryAssetType.PROFILE);
        List<String> otherOrders = plan.candidates().stream()
                .map(PreventiveTaskSelector.Candidate::otherOrderCode)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        LOGGER.info("Preventive tasks {} for order {}: created={}, alreadyInOrder={}, inOtherOrders={}, otherPackage={}, withoutTypes={} ({})",
                dryRun ? "previewed" : "generated", order.getCode(), sumOf(createdByAssetType), skippedAssets,
                count(plan, GenerationOutcome.IN_OTHER_ORDER, null), count(plan, GenerationOutcome.OTHER_PACKAGE, null),
                count(plan, GenerationOutcome.NO_TASK_TYPES, null), plan.assetTypes());

        WorkloadEstimate estimate = dryRun ? workloadEstimator.estimate(order, planned) : workloadEstimator.estimate(order);
        return new GeneratePreventiveTasksResponse(sumOf(createdByAssetType), skippedProfiles, order.getTasks().size() + planned.size(),
                estimate.estimatedMinutes(), estimate.estimatedShifts(), skippedAssets, createdByAssetType,
                count(plan, GenerationOutcome.IN_OTHER_ORDER, null), otherOrders,
                count(plan, GenerationOutcome.OTHER_PACKAGE, null), count(plan, GenerationOutcome.NO_TASK_TYPES, null),
                dryRun, dryRun ? lines : List.of());
    }

    /**
     * Pone en fila lo que escribe tareas en un mismo EP: la generacion, para que dos a la vez no den el
     * mismo activo por libre en dos ordenes, y el alta a mano, para no chocar con ella en la secuencia.
     * Se suelta al terminar la transaccion.
     *
     * <p>Dos cerrojos, siempre en este orden: el de todas las generaciones ({@link #ANY_PACKAGE_LOCK}),
     * compartido, y el del EP. Una orden sin EP puede llevarse activos de cualquier EP, asi que coge el
     * primero en exclusiva: espera a que no haya ninguna otra generacion, y las demas a ella.</p>
     */
    private void lockGeneration(MaintenanceOrder order) {
        if (order.getExecutionPackageId() == null) {
            repository.advisoryTransactionLock(ANY_PACKAGE_LOCK);
            return;
        }
        repository.advisoryTransactionLockShared(ANY_PACKAGE_LOCK);
        repository.advisoryTransactionLock(generationLockKey(order));
    }

    static long generationLockKey(MaintenanceOrder order) {
        return AdvisoryLockKeys.of("mto-maintenance:generate-tasks:" + generationScope(order));
    }

    /**
     * Lo que la generacion ya no deja pasar tampoco entra a mano: un activo de otro EP que la orden (una
     * orden es de un solo EP: su proyecto de almacen y el informe mensual lo son), y en un preventivo uno
     * con una tarea abierta en otra orden preventiva sin terminar, que se haria dos veces. En una
     * correctiva o una inspeccion, un activo con su preventivo pendiente si entra: es otro trabajo.
     */
    private void requireFitsTheOrder(MaintenanceOrder order, CatenaryAsset asset) {
        if (order.getExecutionPackageId() != null && asset.getExecutionPackageId() != null
                && !order.getExecutionPackageId().equals(asset.getExecutionPackageId())) {
            throw new ValidationException("assetId: " + asset.getCode() + " is in execution package " + asset.getExecutionPackageId()
                    + " and order " + order.getCode() + " in " + order.getExecutionPackageId() + "; it goes in an order of its own package");
        }
        if (order.getType() != MaintenanceOrderType.PREVENTIVE) {
            return;
        }
        lockAssetsWithoutPackage(order, List.of(asset));
        repository.findOpenPreventiveTasksElsewhere(List.of(asset.getId()), order.getId()).stream().findFirst().ifPresent(found -> {
            throw new ValidationException("assetId: " + asset.getCode() + " already has an open task in preventive order "
                    + found.getOrderCode() + "; it is done there");
        });
    }

    /**
     * Un activo sin EP (un hueco de los datos maestros) no se descarta por EP, asi que dos generaciones de
     * dos EP distintos, cada una con su cerrojo, podrian darlo por libre a la vez. Se pone en fila por
     * activo, ordenados por clave, despues de los cerrojos de la generacion. Devuelve si cogio alguno: la
     * seleccion se repite entonces, para ver lo que confirmo quien lo tuviera.
     */
    private boolean lockAssetsWithoutPackage(MaintenanceOrder order, List<CatenaryAsset> assets) {
        if (order.getExecutionPackageId() == null) {
            return false;
        }
        List<Long> keys = assets.stream()
                .filter(asset -> asset.getExecutionPackageId() == null && asset.getId() != null)
                .map(asset -> assetLockKey(asset.getId()))
                .distinct()
                .sorted()
                .toList();
        keys.forEach(repository::advisoryTransactionLock);
        return !keys.isEmpty();
    }

    static long assetLockKey(UUID assetId) {
        return AdvisoryLockKeys.of("mto-maintenance:generate-tasks:asset-" + assetId);
    }

    private static String generationScope(MaintenanceOrder order) {
        return order.getExecutionPackageId() != null ? "EP-" + order.getExecutionPackageId() : "order-" + order.getId();
    }

    private static int count(PreventiveTaskSelector.Plan plan, GenerationOutcome outcome, CatenaryAssetType type) {
        return (int) plan.candidates().stream()
                .filter(candidate -> candidate.outcome() == outcome && (type == null || candidate.asset().getType() == type))
                .count();
    }

    private static int sumOf(Map<CatenaryAssetType, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static GenerationPreviewLine previewLine(PreventiveTaskSelector.Candidate candidate) {
        CatenaryAsset asset = candidate.asset();
        List<String> codes = candidate.taskTypes().stream().map(MaintenanceTaskType::getCode).sorted().toList();
        boolean withChecklist = candidate.withChecklist() || candidate.taskTypes().stream().anyMatch(MaintenanceTaskType::getDiagnostic);
        return new GenerationPreviewLine(asset.getId(), asset.getCode(), asset.getName(), asset.getType(), asset.getTrackId(),
                asset.getConnectedTrackId(), asset.getStartKp(), codes, withChecklist, candidate.outcome(), candidate.otherOrderCode());
    }

    private static String describe(CatenaryAsset asset) {
        String kind = switch (asset.getType()) {
            case SECTION_INSULATOR -> "section insulator";
            case DISCONNECTOR -> "disconnector";
            default -> "profile";
        };
        return "Preventive maintenance of " + kind + " " + asset.getName() + (asset.getStartKp() == null ? "" : " (kp " + asset.getStartKp() + ")");
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse start(UUID orderId, UUID taskId, StartTaskRequest request) {
        MaintenanceTask task = writableTask(orderId, taskId);
        requireOrderInProgress(task.getOrder());
        if (task.getStatus() != MaintenanceTaskStatus.PENDING) {
            throw new InvalidTransitionException("Task " + task.getSequence() + " is " + task.getStatus() + " and cannot be started");
        }
        MaintenanceShift shift = workingShift(task, request.shiftId());
        task.setShift(shift);
        task.setStartedAt(Instant.now());
        task.setStatus(MaintenanceTaskStatus.IN_PROGRESS);
        if (request.assignedUser() != null && !request.assignedUser().isBlank()) {
            task.setAssignedUser(request.assignedUser().trim());
        }
        return mapper.toResponse(repository.save(task));
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse complete(UUID orderId, UUID taskId, CompleteTaskRequest request) {
        MaintenanceTask task = writableTask(orderId, taskId);
        MaintenanceOrder order = task.getOrder();
        requireOrderInProgress(order);
        if (!task.isOpen()) {
            throw new InvalidTransitionException("Task " + task.getSequence() + " is " + task.getStatus() + " and cannot be completed");
        }
        // Los tipos de tarea se aplican ANTES de comprobar el turno: son ellos los que dicen si el
        // trabajo exige posesion total.
        if (request.taskTypeCodes() != null && !request.taskTypeCodes().isEmpty()) {
            task.getTaskTypes().clear();
            task.getTaskTypes().addAll(lookups.taskTypes(request.taskTypeCodes()));
        }
        MaintenanceShift shift = workingShift(task, request.shiftId());
        Instant now = Instant.now();
        if (request.notes() != null) {
            task.setNotes(request.notes());
        }
        if (request.defectsFound() != null) {
            task.setDefectsFound(request.defectsFound());
        }
        if (request.photoRefs() != null) {
            task.setPhotoRefs(new ArrayList<>(request.photoRefs()));
        }
        List<String> unanswered = task.getCheckItems().stream()
                .filter(item -> Boolean.TRUE.equals(item.getRequiresMeasure()) && item.getItemResult() == null)
                .map(AbstractChecklistItem::getCode)
                .toList();
        if (!unanswered.isEmpty()) {
            throw new ValidationException("Check items without result: " + String.join(", ", unanswered));
        }

        task.setShift(shift);
        if (task.getStartedAt() == null) {
            task.setStartedAt(now);
        }
        task.setCompletedAt(now);
        task.setStatus(MaintenanceTaskStatus.COMPLETED);

        List<MaintenanceMaterialUsage> used = new ArrayList<>();
        if (request.materials() != null) {
            for (TaskMaterialRequest material : request.materials()) {
                MaintenanceMaterialUsage line = lineFactory.buildLine(order, task, material.materialId(), material.materialCode(),
                        material.warehouseId(), material.quantity(), material.unit(), true);
                // Lo usado en el perfil ya esta consumido: previsto = consumido, y se reserva al final
                // para que el cierre de la orden lo consuma contra stock.
                line.setConsumedQuantity(material.quantity());
                used.add(lineFactory.saveLine(line));
            }
        }

        if (request.inlineDefects() != null) {
            for (InlineDefectRequest inline : request.inlineDefects()) {
                registerInlineDefect(task, shift, inline, request.isWorkComplete(), request.repairPlannedDate(), now);
            }
        }

        MaintenanceTask saved = repository.save(task);
        // Stock lo ultimo, cuando todo lo de aqui ya esta en la base. Una reserva hecha antes de que
        // fallara otro material de la lista (desconocido, repetido) o un conflicto de version se
        // quedaba ACTIVE en stock con su linea deshecha, y el reintento creaba otra linea y otra
        // reserva: la clave de idempotencia sale del id de la linea, y la linea era nueva.
        repository.flush();
        used.forEach(stock::reserve);

        LOGGER.info("Task {} of order {} completed in shift {}", task.getSequence(), order.getCode(), shift.getCode());
        return mapper.toResponse(saved);
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse cancel(UUID orderId, UUID taskId, CancelTaskRequest request) {
        MaintenanceTask task = writableTask(orderId, taskId);
        if (!task.isOpen()) {
            throw new InvalidTransitionException("Task " + task.getSequence() + " is " + task.getStatus() + " and cannot be cancelled");
        }
        task.setStatus(MaintenanceTaskStatus.CANCELLED);
        task.setNotes(task.getNotes() == null ? "Cancelled: " + request.reason() : task.getNotes() + "\nCancelled: " + request.reason());
        return mapper.toResponse(repository.save(task));
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse updateCheckItem(UUID orderId, UUID taskId, UUID itemId, CheckItemUpdateRequest request) {
        return patchCheckItem(orderId, taskId, itemId, MergePatch.of(request));
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse patchCheckItem(UUID orderId, UUID taskId, UUID itemId, MergePatch<CheckItemUpdateRequest> patch) {
        MaintenanceTask task = writableTask(orderId, taskId);
        if (!task.isOpen()) {
            throw new InvalidTransitionException("Task " + task.getSequence() + " is " + task.getStatus() + "; its check items are frozen");
        }
        MaintenanceTaskCheckItem item = task.getCheckItems().stream()
                .filter(candidate -> candidate.getId().equals(itemId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Check item", itemId));
        ChecklistRules.apply(item, patch);
        return mapper.toResponse(repository.save(task));
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse assignToShift(UUID shiftId, UUID taskId) {
        MaintenanceTask task = repository.findById(taskId).orElseThrow(() -> new NotFoundException("Maintenance task", taskId));
        MaintenanceShift shift = lookups.shift(shiftId);
        scope.requireShift(shift);
        scope.requireOrder(task.getOrder());
        if (!ShiftStateMachine.allowsUpdate(shift.getStatus())) {
            throw new InvalidTransitionException("Shift " + shift.getCode() + " is " + shift.getStatus() + " and does not accept tasks");
        }
        if (task.getStatus() != MaintenanceTaskStatus.PENDING) {
            throw new InvalidTransitionException("Only pending tasks can be assigned to a shift");
        }
        ShiftRules.requireSameTrack(shift, task);
        ShiftRules.requireCompatiblePossession(shift, task);
        ShiftRules.requireEquipment(shift, task);
        task.setShift(shift);
        return mapper.toResponse(repository.save(task));
    }

    @Override
    @Transactional
    public MaintenanceTaskResponse unassignFromShift(UUID shiftId, UUID taskId) {
        MaintenanceShift shift = lookups.shift(shiftId);
        MaintenanceTask task = repository.findByIdAndShiftId(taskId, shiftId).orElseThrow(() -> new NotFoundException("Maintenance task", taskId));
        scope.requireShift(shift);
        scope.requireOrder(task.getOrder());
        if (!ShiftStateMachine.allowsUpdate(shift.getStatus())) {
            throw new InvalidTransitionException("Shift " + shift.getCode() + " is " + shift.getStatus() + " and its tasks no longer change");
        }
        if (!task.isOpen()) {
            throw new InvalidTransitionException("Task " + task.getSequence() + " is " + task.getStatus() + "; only an open task is taken out of a shift");
        }
        task.returnToOrder();
        return mapper.toResponse(repository.save(task));
    }

    @Override
    @Transactional(readOnly = true)
    public List<MaintenanceTaskResponse> findByShift(UUID shiftId, MaintenanceTaskStatus status) {
        lookups.shift(shiftId);
        return repository.findByShiftIdOrderBySequenceAsc(shiftId).stream()
                .filter(task -> status == null || task.getStatus() == status)
                .map(mapper::toResponse)
                .toList();
    }

    private MaintenanceTask task(UUID orderId, UUID taskId) {
        lookups.order(orderId);
        return repository.findByIdAndOrderId(taskId, orderId).orElseThrow(() -> new NotFoundException("Maintenance task", taskId));
    }

    /** La tarea para escribir en ella: su orden tiene que estar en el ambito de quien escribe. */
    private MaintenanceTask writableTask(UUID orderId, UUID taskId) {
        MaintenanceTask task = task(orderId, taskId);
        scope.requireOrder(task.getOrder());
        return task;
    }

    private void attachChecklist(MaintenanceTask task, CatenaryAsset asset) {
        Optional<InspectionTemplate> template = lookups.activeTemplate(asset);
        template.ifPresent(value -> value.getItems().forEach(item -> task.getCheckItems().add(MaintenanceTaskCheckItem.fromTemplate(task, item))));
    }

    /**
     * El turno en que se trabaja: en el ambito de quien escribe (como al asignar: iniciar o completar
     * tambien ata la tarea al turno, y lo que se haga en ella sale en su parte), en curso, de la misma
     * via y con una posesion compatible con la tarea.
     */
    private MaintenanceShift workingShift(MaintenanceTask task, UUID shiftId) {
        MaintenanceShift shift = lookups.shift(shiftId);
        scope.requireShift(shift);
        ShiftRules.requireInProgress(shift);
        ShiftRules.requireSameTrack(shift, task);
        ShiftRules.requireCompatiblePossession(shift, task);
        ShiftRules.requireEquipment(shift, task);
        return shift;
    }

    private void registerInlineDefect(MaintenanceTask task, MaintenanceShift shift, InlineDefectRequest inline,
                                      boolean workComplete, java.time.LocalDate repairPlannedDate, Instant now) {
        CatenaryAsset asset = task.getAsset() != null ? task.getAsset() : task.getOrder().getAsset();
        CatenaryDefect defect = CatenaryDefect.builder()
                .code(codeGenerator.nextDefectCode())
                .asset(asset)
                .order(task.getOrder())
                .foundInTask(task)
                .severity(inline.severity())
                .description(inline.description().trim())
                .technicalNotes(inline.technicalNotes())
                .detectedAt(now)
                .correctionType(inline.correctionType())
                .partsReplaced(inline.partsReplaced())
                .photoRefs(new ArrayList<>(task.getPhotoRefs()))
                .build();
        defect.locateAt(asset);
        if (workComplete) {
            defect.setStatus(DefectStatus.RESOLVED);
            defect.setResolvedAt(now);
            defect.setResolvedInShift(shift);
            defect.setResolutionNotes(inline.correctionType() == null ? "Corrected during the shift" : inline.correctionType());
        } else {
            defect.setStatus(DefectStatus.OPEN);
            defect.setRepairPlannedDate(repairPlannedDate);
        }
        CatenaryDefect saved = defectRepository.save(defect);
        history.recordDefectChange(saved, null, saved.getStatus().name(),
                "Found in task " + task.getSequence() + " of order " + task.getOrder().getCode() + " during shift " + shift.getCode());
    }

    private static void requireAcceptsTasks(MaintenanceOrder order) {
        if (order.isTerminal()) {
            throw new InvalidTransitionException("Order " + order.getCode() + " is " + order.getStatus() + " and does not accept tasks");
        }
    }

    private static void requireOrderInProgress(MaintenanceOrder order) {
        if (!order.isInProgress()) {
            throw new InvalidTransitionException("Order " + order.getCode() + " is " + order.getStatus()
                    + ": tasks can only be started or completed while the order is IN_PROGRESS");
        }
    }
}
