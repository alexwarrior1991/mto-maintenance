package com.alejandro.mtomaintenance;

import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataEntityNames;
import com.alejandro.mtomaintenance.application.service.BudgetedOperations;
import com.alejandro.mtomaintenance.application.service.CatenaryAssetService;
import com.alejandro.mtomaintenance.application.service.CatenaryDefectService;
import com.alejandro.mtomaintenance.application.service.DomainEventPublisher;
import com.alejandro.mtomaintenance.application.service.EntityAuditService;
import com.alejandro.mtomaintenance.application.service.InboxMessageService;
import com.alejandro.mtomaintenance.application.service.InspectionTemplateService;
import com.alejandro.mtomaintenance.application.service.MaintenanceCodeGenerator;
import com.alejandro.mtomaintenance.application.service.MaintenanceInspectionService;
import com.alejandro.mtomaintenance.application.service.MaintenanceMaterialUsageService;
import com.alejandro.mtomaintenance.application.service.MaintenanceOrderService;
import com.alejandro.mtomaintenance.application.service.MaintenanceOverviewService;
import com.alejandro.mtomaintenance.application.service.MaintenanceReportService;
import com.alejandro.mtomaintenance.application.service.MaintenanceShiftService;
import com.alejandro.mtomaintenance.application.service.MaintenanceTaskService;
import com.alejandro.mtomaintenance.application.service.MaintenanceTaskTypeService;
import com.alejandro.mtomaintenance.application.service.MaintenanceTeamService;
import com.alejandro.mtomaintenance.application.service.IncomingEventHandler;
import com.alejandro.mtomaintenance.application.service.MasterDataEntityHandler;
import com.alejandro.mtomaintenance.application.service.MasterDataEventHandler;
import com.alejandro.mtomaintenance.application.service.MasterDataEventProcessor;
import com.alejandro.mtomaintenance.application.service.PreventiveDueSoonService;
import com.alejandro.mtomaintenance.application.service.ReportExportService;
import com.alejandro.mtomaintenance.application.service.StatusHistoryService;
import com.alejandro.mtomaintenance.application.service.StockClient;
import com.alejandro.mtomaintenance.application.service.StockSyncRetryService;
import com.alejandro.mtomaintenance.application.service.WorkloadEstimator;
import com.alejandro.mtomaintenance.application.dto.asset.CatenaryAssetRequest;
import com.alejandro.mtomaintenance.application.dto.asset.CatenaryAssetResponse;
import com.alejandro.mtomaintenance.application.dto.defect.CatenaryDefectResponse;
import com.alejandro.mtomaintenance.application.dto.history.StatusHistoryResponse;
import com.alejandro.mtomaintenance.application.dto.inspection.CreateCorrectiveOrderRequest;
import com.alejandro.mtomaintenance.application.dto.inspection.CreateDefectFromInspectionRequest;
import com.alejandro.mtomaintenance.application.dto.inspection.MaintenanceInspectionRequest;
import com.alejandro.mtomaintenance.application.dto.inspection.MaintenanceInspectionResponse;
import com.alejandro.mtomaintenance.application.dto.material.MaterialUsageRequest;
import com.alejandro.mtomaintenance.application.dto.material.MaterialUsageResponse;
import com.alejandro.mtomaintenance.application.dto.order.AssignOrderRequest;
import com.alejandro.mtomaintenance.application.dto.order.CompleteOrderRequest;
import com.alejandro.mtomaintenance.application.dto.order.MaintenanceOrderRequest;
import com.alejandro.mtomaintenance.application.dto.order.MaintenanceOrderResponse;
import com.alejandro.mtomaintenance.application.dto.order.PlanOrderRequest;
import com.alejandro.mtomaintenance.application.dto.report.MonthlyReportResponse;
import com.alejandro.mtomaintenance.application.dto.report.ProgressReportResponse;
import com.alejandro.mtomaintenance.application.dto.shift.CloseShiftRequest;
import com.alejandro.mtomaintenance.application.dto.shift.MaintenanceShiftRequest;
import com.alejandro.mtomaintenance.application.dto.shift.MaintenanceShiftResponse;
import com.alejandro.mtomaintenance.application.dto.shift.ShiftReportResponse;
import com.alejandro.mtomaintenance.application.dto.shift.CancelShiftRequest;
import com.alejandro.mtomaintenance.application.dto.shift.StartShiftRequest;
import com.alejandro.mtomaintenance.application.dto.task.CompleteTaskRequest;
import com.alejandro.mtomaintenance.application.dto.task.GeneratePreventiveTasksRequest;
import com.alejandro.mtomaintenance.application.dto.task.GeneratePreventiveTasksResponse;
import com.alejandro.mtomaintenance.application.dto.task.GenerationSelection;
import com.alejandro.mtomaintenance.application.dto.task.InlineDefectRequest;
import com.alejandro.mtomaintenance.application.dto.task.MaintenanceTaskResponse;
import com.alejandro.mtomaintenance.application.exception.InvalidTransitionException;
import com.alejandro.mtomaintenance.application.exception.NotFoundException;
import com.alejandro.mtomaintenance.application.exception.ShiftException;
import com.alejandro.mtomaintenance.application.exception.ValidationException;
import com.alejandro.mtomaintenance.application.dto.shift.MaintenanceShiftUpdateRequest;
import com.alejandro.mtomaintenance.application.dto.shift.ShiftInstrumentResponse;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CrewPersonRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceInstrumentRepository;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.alejandro.mtomaintenance.configuration.async.AsyncConfiguration;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetSwitch;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DisconnectorDriveType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.InspectionResult;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenancePriority;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.PossessionType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.ShiftStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.StockSyncStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.TrackKind;
import com.alejandro.mtomaintenance.infrastructure.messaging.outbox.OutboxMessageRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryAssetRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryAssetSwitchRepository;
import org.springframework.data.domain.PageRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.alejandro.mtomaintenance.support.PostgreSQLTestContainer;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.tracing.Tracer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.thread.Threading;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.alejandro.mtomaintenance.configuration.scheduling.SchedulingConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * El unico {@code @SpringBootTest}: arranca el contexto entero contra un PostgreSQL real sin
 * sustituir ningun servicio por un mock. Es lo que detecta un {@code @Service} que no llega a ser
 * bean (un {@code @ConditionalOnBean} en una clase escaneada, por ejemplo) antes de empaquetar.
 */
@SpringBootTest(properties = {
        // No hay broker ni mto-stock en este test. El cableado del canal se comprueba en
        // MessagingLayerTest y el cliente de stock en StockClientTest, ninguno de los dos los necesita.
        "app.rabbitmq.enabled=false",
        "app.stock.enabled=false"
})
class MtoMaintenanceApplicationTests extends PostgreSQLTestContainer {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registerPostgreSQLProperties(registry);
    }

    @Autowired
    private ApplicationContext context;

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier(AsyncConfiguration.TASK_EXECUTOR)
    private org.springframework.core.task.AsyncTaskExecutor backgroundExecutor;

    @Autowired(required = false)
    private MasterDataEventHandler masterDataEventHandler;

    @Autowired(required = false)
    private List<MasterDataEntityHandler> masterDataEntityHandlers;

    @Autowired(required = false)
    private List<IncomingEventHandler> incomingEventHandlers;

    @Autowired(required = false)
    private Tracer tracer;

    @Autowired
    private CatenaryAssetService assetService;

    @Autowired
    private CatenaryAssetRepository assetRepository;

    @Autowired
    private CatenaryAssetSwitchRepository switchRepository;

    @Autowired
    private MaintenanceOrderService orderService;

    @Autowired
    private MaintenanceTaskService taskService;

    @Autowired
    private MaintenanceShiftService shiftService;

    @Autowired
    private MaintenanceMaterialUsageService materialService;

    @Autowired
    private MaintenanceInspectionService inspectionService;

    @Autowired
    private CatenaryDefectService defectService;

    @Autowired
    private StatusHistoryService historyService;

    @Autowired
    private MaintenanceReportService reportService;

    @Autowired
    private DomainEventPublisher domainEventPublisher;

    @Autowired
    private OutboxMessageRepository outboxMessageRepository;

    @Autowired
    private MaintenanceInstrumentRepository instrumentRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CrewPersonRepository crewPersonRepository;

    @Test
    void contextLoads() {
        assertNotNull(masterDataEventHandler);
    }

    /**
     * Lo que corre de fondo va en hilos virtuales, y con el {@code SecurityContext} de quien lo encola.
     * Que Tomcat, {@code @Scheduled} y los listeners tambien lo hacen lo pone
     * {@code spring.threads.virtual.enabled}, que se comprueba aqui por si alguien lo quita del YAML.
     */
    @Test
    void theBackgroundExecutorRunsOnVirtualThreadsWithTheCallersIdentity() throws Exception {
        assertThat(context.getEnvironment().getProperty("spring.threads.virtual.enabled", Boolean.class)).isTrue();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.TestingAuthenticationToken("planner", null, "ROLE_MAINTENANCE_WRITE"));
        try {
            java.util.concurrent.CompletableFuture<String> background = new java.util.concurrent.CompletableFuture<>();
            backgroundExecutor.execute(() -> background.complete(Thread.currentThread().isVirtual() + ":"
                    + org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getName()));
            assertThat(background.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("true:planner");
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void everyBusinessServiceIsInTheContext() {
        for (Class<?> service : BusinessServices.ALL) {
            assertThat(context.getBeanNamesForType(service))
                    .withFailMessage("""
                            No hay ningun bean de %s en el contexto. Los controladores lo piden por \
                            constructor, asi que la aplicacion no arranca. Comprobar que su impl \
                            sigue anotado con @Service y que no ha vuelto un @ConditionalOnBean: \
                            esa anotacion solo vale en autoconfiguraciones y aqui es siempre falsa.""",
                            service.getSimpleName())
                    .isNotEmpty();
        }
    }

    @Test
    void theMasterDataHandlersAreRegistered() {
        assertThat(masterDataEntityHandlers)
                .withFailMessage("No hay ningun MasterDataEntityHandler en el contexto")
                .isNotNull();
        assertThat(masterDataEntityHandlers)
                .extracting(MasterDataEntityHandler::entityName)
                .containsAll(BusinessServices.HANDLED_ENTITIES);
    }

    /** Las entidades de mto-resources que llegan por su cola tienen cada una su manejador (V19, y V23 los instrumentos). */
    @Test
    void theResourcesHandlersAreRegistered() {
        assertThat(incomingEventHandlers)
                .withFailMessage("No hay ningun IncomingEventHandler en el contexto")
                .isNotNull();
        assertThat(incomingEventHandlers)
                .filteredOn(handler -> "mto-resources".equals(handler.sourceService()))
                .extracting(IncomingEventHandler::entityName)
                .containsExactlyInAnyOrder("person", "team", "vehicle", "instrument");
    }

    @Test
    void theTracingBridgeIsInTheContext() {
        assertNotNull(tracer);
    }

    /**
     * La configuracion de la aplicacion enciende los hilos virtuales (Tomcat, los @Scheduled, el
     * consumidor y el circuito de stock los toman de esta misma condicion), y el pool de conexiones,
     * que pasa a ser el limite real, es el configurado: 10 por defecto en application.yaml, y aqui el
     * de PostgreSQLTestContainer, que lo baja para que los contextos cacheados quepan en PostgreSQL.
     */
    @Test
    void theApplicationRunsOnVirtualThreadsWithTheConfiguredConnectionPool() throws Exception {
        assertTrue(Threading.VIRTUAL.isActive(context.getEnvironment()), "spring.threads.virtual.enabled");
        assertEquals(context.getEnvironment().getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class),
                context.getBean(DataSource.class).unwrap(HikariDataSource.class).getMaximumPoolSize());

        StandardEnvironment defaults = new StandardEnvironment();
        new YamlPropertySourceLoader().load("application", new ClassPathResource("application.yaml"))
                .forEach(defaults.getPropertySources()::addLast);
        assertEquals(10, defaults.getProperty("spring.datasource.hikari.maximum-pool-size", Integer.class),
                "the default of DATABASE_POOL_MAX_SIZE");
        // Esperar una conexion, por debajo del read-timeout del gateway (15 s): pasado, un 503 que el cliente ve.
        assertEquals(10_000L, context.getBean(DataSource.class).unwrap(HikariDataSource.class).getConnectionTimeout());
        assertEquals(10_000L, defaults.getProperty("spring.datasource.hikari.connection-timeout", Long.class),
                "the default of DATABASE_POOL_CONNECTION_TIMEOUT");
        assertEquals(4, defaults.getProperty("spring.task.scheduling.pool.size", Integer.class),
                "el pool de los @Scheduled, el de SchedulingConfiguration, con hilos virtuales y sin ellos");
    }

    /**
     * Dos pasadas {@code fixedDelay} corren a la vez en el planificador de {@link SchedulingConfiguration},
     * con hilos virtuales y sin ellos: cada una espera a que la otra haya empezado, asi que con un solo
     * hilo la segunda no empezaria nunca mientras la primera espera. Es lo que no hacia el planificador de
     * Boot (con hilos virtuales corre todas las tareas {@code fixedDelay} en su unico hilo, y sin ellos su
     * pool es de uno): el relay del outbox esperando los confirms del broker, o el reintento de stock
     * esperando a mto-stock, paraban el latido de las operaciones de fondo, y otra replica las daba por
     * abandonadas mientras seguian trabajando.
     */
    @Test
    void theScheduledPassesRunAtTheSameTimeWithVirtualThreadsAndWithout() {
        for (boolean virtual : List.of(true, false)) {
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
                    .withUserConfiguration(SchedulingConfiguration.class, TwoWaitingPasses.class)
                    .withPropertyValues("spring.threads.virtual.enabled=" + virtual, "spring.task.scheduling.pool.size=4")
                    .run(started -> {
                        TwoWaitingPasses passes = started.getBean(TwoWaitingPasses.class);
                        try {
                            assertTrue(passes.bothStarted.await(10, TimeUnit.SECONDS),
                                    "las dos pasadas a la vez, con spring.threads.virtual.enabled=" + virtual);
                            assertEquals(Set.of(virtual), passes.onVirtualThreads, "hilos virtuales solo con la bandera");
                        } finally {
                            passes.release.countDown();
                        }
                    });
        }
    }

    /**
     * Sin {@code @Configuration} a proposito: una clase anidada con ella sustituiria la configuracion
     * de este {@code @SpringBootTest}. {@code @EnableScheduling} basta para que el runner la procese.
     */
    @EnableScheduling
    static class TwoWaitingPasses {

        final CountDownLatch bothStarted = new CountDownLatch(2);
        final CountDownLatch release = new CountDownLatch(1);
        final Set<Boolean> onVirtualThreads = ConcurrentHashMap.newKeySet();

        @Scheduled(fixedDelay = 60_000)
        void first() throws InterruptedException {
            pass();
        }

        @Scheduled(fixedDelay = 60_000)
        void second() throws InterruptedException {
            pass();
        }

        private void pass() throws InterruptedException {
            onVirtualThreads.add(Thread.currentThread().isVirtual());
            bothStarted.countDown();
            release.await(30, TimeUnit.SECONDS);
        }
    }

    /**
     * Con el broker apagado el publicador de eventos es el NoOp y no queda ninguna pieza del outbox,
     * pero la tabla si existe (V13) y la entidad valida contra ella: es lo que hace que los flujos de
     * abajo, que pasan por todos los ganchos, no escriban nada y arranquen sin RabbitMQ. Se compara
     * antes y despues porque la base es la misma que usa OutboxRelayDataJpaTest, que deja filas.
     */
    @Test
    void withTheBrokerOffTheEventsAreNotPublishedAndTheOutboxStaysUntouched() {
        assertFalse(domainEventPublisher.isEnabled());
        assertFalse(context.containsBean("outboxRabbitPublisher"));
        assertFalse(context.containsBean("outboxPublisherScheduler"));
        assertFalse(context.containsBean("outboxEndpoint"));

        long before = outboxMessageRepository.count();
        CatenaryAsset profile = assetRepository.save(profile("14-1.01-" + UUID.randomUUID().toString().substring(0, 8), System.nanoTime(), "14100.000"));
        orderService.create(new MaintenanceOrderRequest("Created without a broker", null, MaintenanceOrderType.CORRECTIVE, null,
                profile.getId(), null, null, null, null));

        assertEquals(before, outboxMessageRepository.count(), "order.created went through the NoOp publisher: nothing written");
    }

    /**
     * El flujo completo del preventivo contra la base real y sin ningun mock: tramo, perfiles, orden,
     * tareas generadas, turno, cierre y la traza que deja (historial de estados y revisiones de Envers).
     * Con {@code app.stock.enabled=false} las lineas de material quedan NOT_REQUESTED.
     */
    @Test
    void aPreventiveOrderRunsProfileByProfileFromDraftToCompletionAgainstTheRealDatabase() {
        long trackId = System.nanoTime();
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        assetRepository.save(profile("12-2.27-" + suffix, trackId, "12847.990"));
        assetRepository.save(profile("12-2.28-" + suffix, trackId, "12899.290"));
        // En otra via del mismo EP: una orden abarca varias, y el informe de esta via no lo cuenta.
        assetRepository.save(CatenaryAsset.builder().code("DSC-E2E-" + suffix).name("HSA-E2E-" + suffix).type(CatenaryAssetType.DISCONNECTOR)
                .trackId(trackId + 1).executionPackageId(6L).startKp(new BigDecimal("13000.000")).endKp(new BigDecimal("13000.000"))
                .driveType(DisconnectorDriveType.MOTOR).build());
        CatenaryAsset insulator = assetRepository.save(CatenaryAsset.builder().code("SIN-E2E-" + suffix).name("SI-E2E-" + suffix)
                .type(CatenaryAssetType.SECTION_INSULATOR).trackId(trackId + 1).connectedTrackId(trackId + 2).executionPackageId(6L)
                .startKp(new BigDecimal("13100.000")).endKp(new BigDecimal("13140.000")).build());
        switchRepository.save(CatenaryAssetSwitch.builder().asset(insulator).code("W31").kp(new BigDecimal("13100.000"))
                .turnoutDenominator(9).trackId(trackId + 1).build());
        CatenaryAsset disabled = profile("12-2.29-" + suffix, trackId, "12950.000");
        disabled.disableLocally();
        assetRepository.save(disabled);
        CatenaryAssetResponse section = assetService.createTrackSection(new CatenaryAssetRequest("SEC-E2E-" + suffix, "E2E section", null, 6L, trackId, null,
                new BigDecimal("12847.990"), new BigDecimal("14078.090"), TrackKind.MAIN, 365));

        MaintenanceOrderResponse order = orderService.create(new MaintenanceOrderRequest("E2E preventive", null, MaintenanceOrderType.PREVENTIVE, null,
                section.id(), null, null, null, null));
        assertTrue(order.code().matches("MO-\\d{6}"), order.code());
        assertEquals(MaintenanceOrderStatus.DRAFT, order.status());
        assertEquals(trackId, order.trackId());

        GeneratePreventiveTasksResponse generated = taskService.generatePreventiveTasks(order.id(), new GeneratePreventiveTasksRequest(null, null, null, null, null));
        assertEquals(2, generated.createdTasks(), "One task per enabled profile of the section");
        assertEquals(1, generated.estimatedShifts());
        assertEquals(2, taskService.generatePreventiveTasks(order.id(), new GeneratePreventiveTasksRequest(null, null, null, null, null)).skippedProfiles(), "Idempotent per profile");
        // Lo que daria anadir los seccionadores de otra via del EP, contra las consultas reales y sin crear nada.
        GeneratePreventiveTasksResponse preview = taskService.generatePreventiveTasks(order.id(), new GeneratePreventiveTasksRequest(null, null, null,
                List.of(new GenerationSelection(CatenaryAssetType.DISCONNECTOR, null, trackId + 1, null, null, null, null, null, null)), true));
        assertEquals(1, preview.createdTasks());
        assertEquals(3, preview.totalTasks());
        assertEquals(List.of("RP-06", "RP-07"), preview.assets().getFirst().taskTypeCodes(),
                "A motor disconnector gets RP-06 and RP-07 from the real catalogue");
        GeneratePreventiveTasksResponse insulators = taskService.generatePreventiveTasks(order.id(), new GeneratePreventiveTasksRequest(null, null, null,
                List.of(new GenerationSelection(CatenaryAssetType.SECTION_INSULATOR, null, trackId + 1, null, null, null, null, null, null)), true));
        assertEquals(List.of("RG-03", "RG-04", "RP-02", "RP-03"), insulators.assets().getFirst().taskTypeCodes(),
                "An insulator with a turnout gets the revisions of its turnouts too, read from its switches in the generation's transaction");
        assertEquals(2, taskService.findByOrder(order.id()).size(), "A preview creates nothing");

        MaterialUsageResponse material = materialService.register(order.id(), new MaterialUsageRequest(UUID.randomUUID(), "GA70", UUID.randomUUID(),
                new BigDecimal("4"), "ud", null, null));
        assertEquals(StockSyncStatus.NOT_REQUESTED, material.stockSyncStatus());

        orderService.plan(order.id(), new PlanOrderRequest(LocalDate.now().plusDays(1), "week 5"));
        // La orden se asigna al usuario de una persona de mto-resources, y el turno lleva su dotacion: sin ella no empieza.
        String assignee = "yossi." + suffix.toLowerCase();
        UUID leaderId = crewPerson("TEAM_LEADER", assignee);
        UUID firstLineman = crewPerson("WORKER", null);
        UUID secondLineman = crewPerson("WORKER", null);
        assertThrows(ValidationException.class, () -> orderService.assign(order.id(), new AssignOrderRequest(null, "nobody." + suffix, null)),
                "A user that is nobody of mto-resources");
        assertEquals(assignee, orderService.assign(order.id(), new AssignOrderRequest(null, assignee.toUpperCase(), null)).assignedUser(),
                "Compared without case, stored as the person carries it");
        assertThrows(InvalidTransitionException.class, () -> orderService.complete(order.id(), new CompleteOrderRequest("too early", null, null)));
        orderService.start(order.id(), "go");

        MaintenanceShiftResponse withoutCrew = shiftService.create(new MaintenanceShiftRequest(LocalDate.now(ZoneOffset.UTC), null, null, null,
                PossessionType.PARTIAL, null, null, null, null, null, 6L, Set.of(trackId), null, null, null, null, null));
        assertThrows(ShiftException.class, () -> shiftService.start(withoutCrew.id(), new StartShiftRequest(null, null)),
                "A shift does not start without its crew");
        shiftService.cancel(withoutCrew.id(), new CancelShiftRequest("no crew"));
        MaintenanceShiftResponse shift = shiftService.create(new MaintenanceShiftRequest(LocalDate.now(ZoneOffset.UTC), null, null, null, PossessionType.PARTIAL, null, null,
                null, null, null, 6L, Set.of(trackId), null, null, null, null, null, null, leaderId, null, Set.of(firstLineman, secondLineman), null));
        assertTrue(shift.code().matches("SH-\\d{6}"), shift.code());
        MaintenanceTaskResponse first = taskService.findByOrder(order.id()).getFirst();
        assertThrows(ShiftException.class, () -> taskService.complete(order.id(), first.id(),
                new CompleteTaskRequest(shift.id(), null, "done", null, true, null, null, null, null)), "The shift has not started yet");
        shiftService.start(shift.id(), new StartShiftRequest(Instant.now().minusSeconds(3600), null));

        for (MaintenanceTaskResponse task : taskService.findByOrder(order.id())) {
            boolean withDefect = task.id().equals(first.id());
            MaintenanceTaskResponse completed = taskService.complete(order.id(), task.id(), new CompleteTaskRequest(shift.id(), null, "checked", null, true, null,
                    withDefect ? java.util.List.of(new InlineDefectRequest(DefectSeverity.LOW, "Loose dropper loop", null, "Reattached", null)) : null, null, null));
            assertEquals(MaintenanceTaskStatus.COMPLETED, completed.status());
            assertEquals(shift.id(), completed.shiftId());
        }
        MaintenanceShiftResponse closed = shiftService.close(shift.id(), new CloseShiftRequest(null, null, null, "smooth night"));
        assertEquals(ShiftStatus.CLOSED, closed.status());
        assertTrue(closed.netWorkMinutes() >= 59, "About an hour from the actual start");
        ShiftReportResponse report = shiftService.report(shift.id());
        assertEquals(2, report.profilesReviewed());
        assertEquals(1, report.defectsFound());
        assertEquals(1, report.defectsResolved());
        assertEquals(2, shiftService.profiles(shift.id(), null).size());

        MaintenanceOrderResponse completed = orderService.complete(order.id(), new CompleteOrderRequest("all profiles done", null, null));

        assertEquals(MaintenanceOrderStatus.COMPLETED, completed.status());
        assertEquals(2, completed.completedTaskCount());
        Instant checkedAt = assetRepository.findById(section.id()).orElseThrow().getLastPreventiveCompletedAt();
        assertTrue(Duration.between(completed.actualEndDate(), checkedAt).abs().compareTo(Duration.ofMillis(1)) < 0,
                "The section is marked as checked at the order's end (timestamptz rounds to microseconds)");
        assertEquals(java.util.List.of("DRAFT", "PLANNED", "ASSIGNED", "IN_PROGRESS", "COMPLETED"),
                historyService.findByOrder(order.id()).stream().map(StatusHistoryResponse::newStatus).toList());
        assertTrue(orderService.findRevisions(order.id(), PageRequest.of(0, 10)).page().totalElements() >= 2, "Envers keeps every state change");
        assertEquals(DefectStatus.RESOLVED, defectService.search(null, null, null, order.id(), null, null, null, null, null, PageRequest.of(0, 10))
                .content().getFirst().status());

        // Los informes se derivan de lo guardado, sin ventana ni filtros opcionales.
        ProgressReportResponse progress = reportService.progress(null, trackId, null, null, null);
        assertEquals(2, progress.totalAssets(), "The disabled profile and the track section are not reportable");
        assertEquals(2, progress.checkedAssets());
        assertEquals(0, new BigDecimal("1.0000").compareTo(progress.completionRatio()));
        MonthlyReportResponse monthly = reportService.monthly(YearMonth.now(ZoneOffset.UTC), null);
        assertTrue(monthly.shiftsClosed() >= 1);
        assertTrue(monthly.ordersCompleted() >= 1);
        assertTrue(monthly.profilesChecked() >= 2);
        assertTrue(monthly.defectsResolved() >= 1);
    }

    /** Una persona de mto-resources, como llega por su evento. */
    private UUID crewPerson(String category, String username) {
        UUID id = UUID.randomUUID();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> crewPersonRepository.upsertFromResources(id,
                "PER-" + id.toString().substring(0, 8), "Person " + id.toString().substring(0, 4), username, username != null,
                username == null ? null : UUID.randomUUID().toString(), username == null ? null : Boolean.TRUE, category, true, null, null, 1L));
        return id;
    }

    /**
     * Los instrumentos de un turno contra la base de verdad: llegan de mto-resources por su upsert nativo,
     * el turno los lleva por codigo, uno con la calibracion caducada esa noche no entra y uno que no ha
     * llegado es 404 MSI-404, sin tocar lo guardado.
     */
    @Test
    void aShiftTakesItsInstrumentsAndRefusesOneWhoseCalibrationExpiredOrThatHasNotArrived() {
        LocalDate night = LocalDate.now(ZoneOffset.UTC).plusDays(3);
        UUID pole = UUID.randomUUID();
        UUID detector = UUID.randomUUID();
        UUID lapsed = UUID.randomUUID();
        String suffix = pole.toString().substring(0, 6).toUpperCase();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            instrumentRepository.upsertFromResources(pole, "EP-" + suffix, "Earthing pole", "EARTHING_POLE", "SN-1", night, true, 1L);
            instrumentRepository.upsertFromResources(detector, "VD-" + suffix, "Voltage detector", "VOLTAGE_DETECTOR", null, null, true, 2L);
            instrumentRepository.upsertFromResources(lapsed, "MS-" + suffix, "Dynamometer", "MEASURING", null, night.minusDays(1), true, 3L);
        });

        MaintenanceShiftResponse shift = shiftService.create(new MaintenanceShiftRequest(night, null, null, null, PossessionType.FULL, null, null,
                null, null, null, 6L, Set.of(System.nanoTime()), null, null, null, null, null, null, null, null, null, Set.of(detector, pole)));
        assertEquals(List.of("EP-" + suffix, "VD-" + suffix), shift.instruments().stream().map(ShiftInstrumentResponse::code).toList());
        assertEquals(night, shift.instruments().getFirst().calibrationExpiresOn(), "Its last valid day is the night of the shift");

        ShiftException expired = assertThrows(ShiftException.class, () -> shiftService.update(shift.id(), new MaintenanceShiftUpdateRequest(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                Set.of(pole, lapsed), shift.version())));
        assertTrue(expired.getMessage().contains("instrument MS-" + suffix + ": calibration expired"), expired.getMessage());
        NotFoundException unknown = assertThrows(NotFoundException.class, () -> shiftService.update(shift.id(), new MaintenanceShiftUpdateRequest(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                Set.of(UUID.randomUUID()), shift.version())));
        assertEquals("Maintenance instrument", unknown.getAggregate());
        assertEquals(2, shiftService.findById(shift.id()).instruments().size(), "A refused change leaves the instruments as they were");
    }

    /** Inspeccion -> defecto -> orden correctiva, con la idempotencia de los dos pasos y el enlace del defecto a la orden. */
    @Test
    void anInspectionWithAMajorDefectProducesADefectAndACorrectiveOrderOnlyOnce() {
        long trackId = System.nanoTime();
        CatenaryAsset profile = assetRepository.save(profile("13-2.10-" + UUID.randomUUID().toString().substring(0, 8), trackId, "13499.290"));

        MaintenanceInspectionResponse inspection = inspectionService.create(new MaintenanceInspectionRequest(profile.getId(), LocalDate.now(), "dana", null,
                InspectionResult.MAJOR_DEFECT, null, "Cracked insulator", "Replace it", null, null, null));
        assertTrue(inspection.code().matches("INS-\\d{6}"), inspection.code());
        assertEquals(14, inspection.items().size(), "The profile checklist is copied from the seeded template");

        CatenaryDefectResponse defect = inspectionService.createDefect(inspection.id(), new CreateDefectFromInspectionRequest(null, null, null, null));
        assertEquals(defect.id(), inspectionService.createDefect(inspection.id(), new CreateDefectFromInspectionRequest(null, null, null, null)).id());
        assertEquals(DefectSeverity.HIGH, defect.severity());
        assertEquals(DefectStatus.OPEN, defect.status());
        assertEquals(CatenaryAssetType.PROFILE, defect.asset().type());

        MaintenanceOrderResponse corrective = inspectionService.createCorrectiveOrder(inspection.id(), new CreateCorrectiveOrderRequest(null, null, null, null, null));
        assertEquals(corrective.id(), inspectionService.createCorrectiveOrder(inspection.id(), new CreateCorrectiveOrderRequest(null, null, null, null, null)).id());
        assertEquals(MaintenanceOrderType.CORRECTIVE, corrective.type());
        assertEquals(MaintenancePriority.HIGH, corrective.priority());
        assertEquals(inspection.id(), corrective.originInspectionId());
        assertEquals(defect.id(), corrective.originDefectId());
        assertEquals(DefectStatus.IN_PROGRESS, defectService.findById(defect.id()).status(), "The defect now waits for the corrective order");
        assertEquals(corrective.id(), defectService.findById(defect.id()).orderId());
        assertEquals(java.util.List.of("OPEN", "IN_PROGRESS"), historyService.findByDefect(defect.id()).stream().map(StatusHistoryResponse::newStatus).toList());
    }

    private static CatenaryAsset profile(String name, long trackId, String kp) {
        return CatenaryAsset.builder().code("PRF-" + name).name(name).type(CatenaryAssetType.PROFILE).trackId(trackId).executionPackageId(6L)
                .startKp(new BigDecimal(kp)).endKp(new BigDecimal(kp)).build();
    }

    /** Lista viva: cada fase que anade un servicio lo anade aqui. */
    static final class BusinessServices {
        static final List<Class<?>> ALL = List.of(
                BudgetedOperations.class,
                CatenaryAssetService.class,
                CatenaryDefectService.class,
                DomainEventPublisher.class,
                EntityAuditService.class,
                InboxMessageService.class,
                com.alejandro.mtomaintenance.application.service.InboxPurgeService.class,
                InspectionTemplateService.class,
                MaintenanceCodeGenerator.class,
                MaintenanceInspectionService.class,
                MaintenanceMaterialUsageService.class,
                MaintenanceOrderService.class,
                MaintenanceOverviewService.class,
                MaintenanceReportService.class,
                MaintenanceShiftService.class,
                MaintenanceTaskService.class,
                MaintenanceTaskTypeService.class,
                MaintenanceTeamService.class,
                MasterDataEventProcessor.class,
                PreventiveDueSoonService.class,
                ReportExportService.class,
                StatusHistoryService.class,
                StockClient.class,
                StockSyncRetryService.class,
                WorkloadEstimator.class);

        static final List<String> HANDLED_ENTITIES = List.of(
                MasterDataEntityNames.PROFILE,
                MasterDataEntityNames.DISCONNECTOR,
                MasterDataEntityNames.SECTION_INSULATOR,
                MasterDataEntityNames.TRACK);

        private BusinessServices() {
        }
    }

    /**
     * The deadline of {@code spring.rabbitmq.connection-timeout} reaches the factory the broker is
     * connected with: without it the RabbitMQ client waits 60 s for a host that does not route. No
     * broker is needed: the factory does not connect until somebody uses it.
     */
    @Test
    void aConnectionToTheBrokerIsNotWaitedForWithoutADeadline() {
        CachingConnectionFactory factory = context.getBean(CachingConnectionFactory.class);

        assertEquals(5000, factory.getRabbitConnectionFactory().getConnectionTimeout());
    }

}
