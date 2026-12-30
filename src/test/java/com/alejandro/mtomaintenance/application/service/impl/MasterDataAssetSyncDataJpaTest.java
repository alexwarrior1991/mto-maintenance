package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.messaging.InboxMessageCommand;
import com.alejandro.mtomaintenance.application.dto.messaging.InboxProcessingResult;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataChangedEvent;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataChangedMessage;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataEntityNames;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataEventContext;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataOperation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByMonth;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressGroup;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter.DefectSituation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapDefect;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapEquipment;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapPole;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapStation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapTrack;
import com.alejandro.mtomaintenance.application.service.InboxMessageService;
import com.alejandro.mtomaintenance.application.service.MasterDataEventHandler;
import com.alejandro.mtomaintenance.configuration.JpaAuditingConfiguration;
import com.alejandro.mtomaintenance.configuration.reports.ReportProperties;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryDefect;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DisconnectorDriveType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.InboxMessageStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrder;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenancePriority;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.SectionInsulatorInstallation;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.TrackKind;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetSwitch;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryAssetRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryAssetSwitchRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InboxMessageRepository;
import com.alejandro.mtomaintenance.application.dto.messaging.IncomingEvent;
import com.alejandro.mtomaintenance.application.dto.messaging.IncomingEventContext;
import com.alejandro.mtomaintenance.application.service.IncomingEventHandler;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTeam;
import com.alejandro.mtomaintenance.application.exception.ValidationException;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CrewPerson;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.FleetVehicle;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.UnavailablePeriod;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceInstrument;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CrewPersonRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.FleetVehicleRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository.Kind;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceInstrumentRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceTeamRepository;
import com.alejandro.mtomaintenance.application.dto.messaging.IncomingEventMessage;
import com.alejandro.mtomaintenance.configuration.messaging.MessagePayloadSignatureVerifier;
import com.alejandro.mtomaintenance.configuration.messaging.MessageSignatureMode;
import com.alejandro.mtomaintenance.configuration.messaging.MessageSignatureProperties;
import com.alejandro.mtomaintenance.configuration.rabbitmq.ConsumerQueueProperties;
import com.alejandro.mtomaintenance.configuration.rabbitmq.MaintenanceEventsProperties;
import com.alejandro.mtomaintenance.configuration.rabbitmq.MasterDataRabbitProperties;
import com.alejandro.mtomaintenance.configuration.rabbitmq.RabbitMqConfiguration;
import com.alejandro.mtomaintenance.configuration.rabbitmq.ResourcesRabbitProperties;
import com.alejandro.mtomaintenance.infrastructure.messaging.rabbitmq.MasterDataEventConsumer;
import com.alejandro.mtomaintenance.infrastructure.messaging.rabbitmq.MasterDataMessageHeaders;
import com.alejandro.mtomaintenance.infrastructure.messaging.rabbitmq.ResourcesEventConsumer;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import com.alejandro.mtomaintenance.support.PostgreSQLTestContainer;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Los eventos de datos maestros, de punta a punta: inbox idempotente, upsert con marca de agua y desactivacion. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
// Las agujas se escriben con JPA, no con SQL nativo como el activo, asi que necesitan el
// listener de auditoria que rellena created_at/created_by. Mismo @Import que EnversAuditDataJpaTest.
@Import({JpaAuditingConfiguration.class, com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceReportRepository.class,
        MaintenanceOverviewRepository.class, InfrastructureNameRepository.class})
class MasterDataAssetSyncDataJpaTest extends PostgreSQLTestContainer {

    private static final String SOURCE_SERVICE = "mto-configuration";

    @DynamicPropertySource
    static void postgreSQLProperties(DynamicPropertyRegistry registry) {
        registerPostgreSQLProperties(registry);
    }

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private InboxMessageRepository inboxMessageRepository;

    @Autowired
    private com.alejandro.mtomaintenance.infrastructure.persistence.repository.InspectionTemplateRepository templateRepository;

    @Autowired
    private com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceInspectionRepository inspectionRepository;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Autowired
    private CatenaryAssetRepository assetRepository;

    @Autowired
    private CatenaryAssetSwitchRepository switchRepository;

    @Autowired
    private MaintenanceTeamRepository teamRepository;

    @Autowired
    private CrewPersonRepository personRepository;

    @Autowired
    private FleetVehicleRepository vehicleRepository;

    @Autowired
    private MaintenanceInstrumentRepository instrumentRepository;

    @Autowired
    private com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceReportRepository reportRepository;

    @Autowired
    private InfrastructureNameRepository nameRepository;

    @Autowired
    private MaintenanceOverviewRepository overviewRepository;

    @Autowired
    private com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOrderRepository orderRepository;

    @Autowired
    private com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceTaskRepository taskRepository;

    @Autowired
    private com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceShiftRepository shiftRepository;

    @Autowired
    private com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceTaskTypeRepository taskTypeRepository;

    @Autowired
    private com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryDefectRepository defectRepository;

    @Test
    void twoDeliveriesOfAProfileLeaveASingleSynchronizedAssetAndOneProcessedInboxRow() {
        InboxMessageService inbox = new InboxMessageServiceImpl(inboxMessageRepository);
        MasterDataEventHandler dispatcher = dispatcher();
        String profileId = String.valueOf(System.nanoTime());
        UUID messageId = UUID.randomUUID();
        MasterDataChangedMessage message = profileMessage(messageId, profileId, "12-2.27", "12847.99", MasterDataOperation.CREATED);

        InboxProcessingResult first = inbox.process(command(messageId, "profile", profileId), () -> dispatcher.handle(message, new MasterDataEventContext(10L)));
        entityManager.flush();
        entityManager.clear();
        InboxProcessingResult second = inbox.process(command(messageId, "profile", profileId), () -> dispatcher.handle(message, new MasterDataEventContext(10L)));
        entityManager.flush();
        entityManager.clear();

        assertEquals(InboxProcessingResult.PROCESSED, first);
        assertEquals(InboxProcessingResult.DUPLICATE_SKIPPED, second);
        CatenaryAsset asset = asset(profileId);
        assertEquals("PRF-" + profileId, asset.getCode());
        assertEquals("12-2.27", asset.getName());
        assertEquals(CatenaryAssetType.PROFILE, asset.getType());
        assertEquals(2L, asset.getTrackId());
        assertEquals(6L, asset.getExecutionPackageId());
        assertEquals(0, new BigDecimal("12847.990").compareTo(asset.getStartKp()));
        assertEquals("A/S S/A", asset.getSectioning());
        assertEquals(10L, asset.getSourceSequenceNumber());
        assertEquals(InboxMessageStatus.PROCESSED, inboxMessageRepository.findByMessageIdAndSourceService(messageId.toString(), SOURCE_SERVICE).orElseThrow().getStatus());
    }

    /**
     * La respuesta de una orden y la lista de sus tareas no cuestan una consulta por tarea. Los servicios
     * de verdad, con sus mappers de verdad, contra PostgreSQL: una orden con cuarenta tareas, cada una en
     * su perfil, con dos tipos (uno por kilometro, que lee el activo) y su checklist. Las asociaciones
     * perezosas se cargan por lotes ({@code hibernate.default_batch_fetch_size}, application.yaml): sin
     * el, la ficha eran mas de ochenta sentencias y la lista mas de ciento veinte, y crecian con la orden.
     */
    @Test
    void anOrderWithManyTasksAndTheListOfItsTasksAreReadInAHandfulOfStatementsNotOnePerTask() {
        int taskCount = 40;
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        CatenaryAsset section = assetRepository.save(CatenaryAsset.builder().code("SEC-N1-" + suffix).name("Section")
                .type(CatenaryAssetType.TRACK_SECTION).trackId(2L).startKp(new BigDecimal("1000.000")).endKp(new BigDecimal("9000.000"))
                .trackKind(TrackKind.MAIN).build());
        var order = orderRepository.save(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrder.builder().code("MO-N1-" + suffix).title("Preventive")
                .type(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderType.PREVENTIVE).priority(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenancePriority.LOW).asset(section).trackId(2L)
                .startKp(new BigDecimal("1000.000")).endKp(new BigDecimal("9000.000")).build());
        var types = taskTypeRepository.findByCodeIn(List.of("RG-01", "RG-08"));
        assertEquals(2, types.size());
        var template = templateRepository.findFirstByAssetTypeAndActiveTrueOrderByTemplateVersionDesc(CatenaryAssetType.PROFILE).orElseThrow();
        for (int index = 1; index <= taskCount; index++) {
            CatenaryAsset profile = assetRepository.save(CatenaryAsset.builder().code("PRF-N1-" + suffix + "-" + index).name("12-2." + index)
                    .type(CatenaryAssetType.PROFILE).trackId(2L).startKp(new BigDecimal(1000 + index * 60)).build());
            var task = com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTask.builder().order(order).sequence(index).description("Profile " + index).asset(profile)
                    .taskTypes(new java.util.LinkedHashSet<>(types)).build();
            template.getItems().forEach(item -> task.getCheckItems().add(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskCheckItem.fromTemplate(task, item)));
            taskRepository.save(task);
        }
        UUID orderId = order.getId();
        entityManager.flush();
        entityManager.clear();

        MaintenanceLookups lookups = new MaintenanceLookups(assetRepository, orderRepository, shiftRepository, teamRepository,
                taskTypeRepository, templateRepository, personRepository);
        MaintenanceScope scope = org.mockito.Mockito.mock(MaintenanceScope.class);
        MaterialStockSynchronizer stock = org.mockito.Mockito.mock(MaterialStockSynchronizer.class);
        org.hibernate.stat.Statistics statistics = entityManager.getEntityManagerFactory().unwrap(org.hibernate.SessionFactory.class).getStatistics();
        boolean statisticsWereEnabled = statistics.isStatisticsEnabled();
        try (var mappers = new org.springframework.context.annotation.AnnotationConfigApplicationContext(
                com.alejandro.mtomaintenance.application.mapper.AuditableMapperImpl.class, com.alejandro.mtomaintenance.application.mapper.CatenaryAssetMapperImpl.class, com.alejandro.mtomaintenance.application.mapper.MaintenanceTeamMapperImpl.class,
                com.alejandro.mtomaintenance.application.mapper.ChecklistMapperImpl.class, com.alejandro.mtomaintenance.application.mapper.MaintenanceOrderMapperImpl.class, com.alejandro.mtomaintenance.application.mapper.MaintenanceTaskMapperImpl.class)) {
            MaintenanceOrderServiceImpl orders = new MaintenanceOrderServiceImpl(orderRepository, assetRepository, defectRepository,
                    inspectionRepository, mappers.getBean(com.alejandro.mtomaintenance.application.mapper.MaintenanceOrderMapper.class), lookups,
                    org.mockito.Mockito.mock(com.alejandro.mtomaintenance.application.service.MaintenanceCodeGenerator.class), org.mockito.Mockito.mock(com.alejandro.mtomaintenance.application.service.StatusHistoryService.class),
                    new WorkloadEstimatorImpl(), stock, org.mockito.Mockito.mock(com.alejandro.mtomaintenance.application.service.EntityAuditService.class), scope);
            MaintenanceTaskServiceImpl tasks = new MaintenanceTaskServiceImpl(taskRepository, assetRepository, defectRepository,
                    mappers.getBean(com.alejandro.mtomaintenance.application.mapper.MaintenanceTaskMapper.class), lookups, org.mockito.Mockito.mock(com.alejandro.mtomaintenance.application.service.MaintenanceCodeGenerator.class),
                    org.mockito.Mockito.mock(com.alejandro.mtomaintenance.application.service.StatusHistoryService.class), new WorkloadEstimatorImpl(),
                    org.mockito.Mockito.mock(MaterialLineFactory.class), stock, org.mockito.Mockito.mock(PreventiveTaskSelector.class),
                    org.mockito.Mockito.mock(org.springframework.transaction.support.TransactionOperations.class),
                    org.mockito.Mockito.mock(GenerationLocks.class), scope);
            statistics.setStatisticsEnabled(true);

            statistics.clear();
            var response = orders.findById(orderId);
            long forTheOrder = statistics.getPrepareStatementCount();
            assertEquals(taskCount, response.taskCount());
            assertTrue(response.estimatedMinutes().signum() > 0, "The estimate walked the task types of every task");

            entityManager.clear();
            statistics.clear();
            var list = tasks.findByOrder(orderId);
            long forTheList = statistics.getPrepareStatementCount();
            assertEquals(taskCount, list.size());
            assertEquals(List.of("RG-01", "RG-08"), list.getFirst().taskTypeCodes());
            assertEquals("PRF-N1-" + suffix + "-1", list.getFirst().asset().code());
            assertEquals(template.getItems().size(), list.getLast().checkItems().size());

            assertTrue(forTheOrder > 0 && forTheList > 0, "The statistics counted the statements");
            assertTrue(forTheOrder <= 10, "An order of " + taskCount + " tasks took " + forTheOrder + " statements: one per task is an N+1");
            assertTrue(forTheList <= 10, "The " + taskCount + " tasks of an order took " + forTheList + " statements: one per task is an N+1");
        } finally {
            statistics.setStatisticsEnabled(statisticsWereEnabled);
        }
    }

    /**
     * El informe de avance, de punta a punta contra PostgreSQL, con lo que cuenta como revisado y lo que
     * no: una tarea completada o una inspeccion (en la ventana, o alguna vez si no hay ventana), o el
     * ultimo preventivo del activo; no una tarea pendiente, ni un activo desactivado, ni un tramo. Por
     * paquete, por via (con el aislador que llega por su otra via y el perfil de otro paquete) y por tipo,
     * con ventana y sin ella. Las cifras son las que daba el informe cuando leia todo el historico de
     * tareas e inspecciones: restringirlo a los activos del informe no cambia ninguna.
     */
    @Test
    void theProgressReportCountsWhatWasWorkedInTheWindowOrEverByPackageTrackAndType() {
        long ep = System.nanoTime();
        long otherEp = ep + 1;
        long track = ep + 2;
        long otherTrack = ep + 3;
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Instant from = Instant.parse("2026-03-01T00:00:00Z");
        Instant to = Instant.parse("2026-03-31T23:59:59Z");
        Instant inside = Instant.parse("2026-03-15T22:30:00Z");
        Instant before = Instant.parse("2026-02-10T22:30:00Z");

        CatenaryAsset section = assetRepository.save(CatenaryAsset.builder().code("SEC-PR-" + suffix).name("Section")
                .type(CatenaryAssetType.TRACK_SECTION).trackId(track).executionPackageId(ep).startKp(new BigDecimal("100.000"))
                .endKp(new BigDecimal("900.000")).trackKind(TrackKind.MAIN).build());
        CatenaryAsset taskInside = progressAsset("P1-" + suffix, CatenaryAssetType.PROFILE, ep, track, "100.000");
        CatenaryAsset taskBefore = progressAsset("P2-" + suffix, CatenaryAssetType.PROFILE, ep, track, "160.000");
        CatenaryAsset inspectedInside = progressAsset("P3-" + suffix, CatenaryAssetType.PROFILE, ep, track, "220.000");
        CatenaryAsset inspectedBefore = progressAsset("P4-" + suffix, CatenaryAssetType.PROFILE, ep, track, "280.000");
        CatenaryAsset preventiveInside = progressAsset("P5-" + suffix, CatenaryAssetType.PROFILE, ep, track, "340.000");
        preventiveInside.setLastPreventiveCompletedAt(inside);
        CatenaryAsset pendingOnly = progressAsset("P6-" + suffix, CatenaryAssetType.PROFILE, ep, track, "400.000");
        CatenaryAsset untouched = progressAsset("P7-" + suffix, CatenaryAssetType.PROFILE, ep, track, "460.000");
        CatenaryAsset disabled = progressAsset("P8-" + suffix, CatenaryAssetType.PROFILE, ep, track, "520.000");
        CatenaryAsset disconnector = progressAsset("D1-" + suffix, CatenaryAssetType.DISCONNECTOR, ep, track, null);
        CatenaryAsset insulator = progressAsset("S1-" + suffix, CatenaryAssetType.SECTION_INSULATOR, ep, otherTrack, null);
        insulator.setConnectedTrackId(track);
        CatenaryAsset ofAnotherPackage = progressAsset("P9-" + suffix, CatenaryAssetType.PROFILE, otherEp, track, "580.000");
        CatenaryAsset onAnotherTrack = progressAsset("P10-" + suffix, CatenaryAssetType.PROFILE, ep, otherTrack, "100.000");

        var order = orderRepository.save(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrder.builder().code("MO-PR-" + suffix).title("Preventive")
                .type(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderType.PREVENTIVE).priority(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenancePriority.LOW).asset(section).trackId(track)
                .executionPackageId(ep).build());
        int sequence = 0;
        progressTask(order, ++sequence, taskInside, inside);
        progressTask(order, ++sequence, taskInside, before);
        progressTask(order, ++sequence, taskBefore, before);
        progressTask(order, ++sequence, pendingOnly, null);
        progressTask(order, ++sequence, disabled, inside);
        progressTask(order, ++sequence, section, inside);
        progressTask(order, ++sequence, disconnector, inside);
        progressTask(order, ++sequence, ofAnotherPackage, before);
        progressTask(order, ++sequence, onAnotherTrack, inside);
        progressInspection("I1-" + suffix, inspectedInside, LocalDate.of(2026, 3, 31));
        progressInspection("I2-" + suffix, inspectedBefore, LocalDate.of(2026, 2, 10));
        progressInspection("I3-" + suffix, insulator, LocalDate.of(2026, 3, 10));
        progressInspection("I4-" + suffix, taskBefore, LocalDate.of(2026, 4, 1));
        entityManager.flush();
        disabled.disableLocally();
        entityManager.flush();
        entityManager.clear();

        MaintenanceReportServiceImpl service = new MaintenanceReportServiceImpl(reportRepository,
                new com.alejandro.mtomaintenance.configuration.reports.ReportProperties("UTC"));
        String e = String.valueOf(ep);
        String t = String.valueOf(track);
        String o = String.valueOf(otherTrack);

        assertEquals(List.of("total 10 checked 6 ratio 0.6000 km 0.180/0.360",
                        e + "|" + t + "|PROFILE 7/3 0.4286 km 0.180/0.360",
                        e + "|" + t + "|DISCONNECTOR 1/1 1.0000 km 0/0",
                        e + "|" + o + "|PROFILE 1/1 1.0000 km 0/0",
                        e + "|" + o + "|SECTION_INSULATOR 1/1 1.0000 km 0/0"),
                progressLines(service.progress(ep, null, null, from, to)), "By package, in the window");
        assertEquals(List.of("total 10 checked 8 ratio 0.8000 km 0.300/0.360",
                        e + "|" + t + "|PROFILE 7/5 0.7143 km 0.300/0.360",
                        e + "|" + t + "|DISCONNECTOR 1/1 1.0000 km 0/0",
                        e + "|" + o + "|PROFILE 1/1 1.0000 km 0/0",
                        e + "|" + o + "|SECTION_INSULATOR 1/1 1.0000 km 0/0"),
                progressLines(service.progress(ep, null, null, null, null)), "By package, without a window: whatever was ever worked");
        assertEquals(List.of("total 10 checked 5 ratio 0.5000 km 0.180/0.360",
                        e + "|" + t + "|PROFILE 7/3 0.4286 km 0.180/0.360",
                        e + "|" + t + "|DISCONNECTOR 1/1 1.0000 km 0/0",
                        e + "|" + t + "|SECTION_INSULATOR 1/1 1.0000 km 0/0",
                        (ep + 1) + "|" + t + "|PROFILE 1/0 0.0000 km 0/0"),
                progressLines(service.progress(null, track, null, from, to)), "By track, in the window");
        assertEquals(List.of("total 10 checked 8 ratio 0.8000 km 0.300/0.360",
                        e + "|" + t + "|PROFILE 7/5 0.7143 km 0.300/0.360",
                        e + "|" + t + "|DISCONNECTOR 1/1 1.0000 km 0/0",
                        e + "|" + t + "|SECTION_INSULATOR 1/1 1.0000 km 0/0",
                        (ep + 1) + "|" + t + "|PROFILE 1/1 1.0000 km 0/0"),
                progressLines(service.progress(null, track, null, null, null)), "By track, without a window");
        assertEquals(List.of("total 7 checked 5 ratio 0.7143 km 0.300/0.360",
                        e + "|" + t + "|PROFILE 7/5 0.7143 km 0.300/0.360"),
                progressLines(service.progress(ep, track, CatenaryAssetType.PROFILE, null, to)), "By package, track and type, until a date");
        assertEquals(List.of("total 1 checked 0 ratio 0.0000 km 0/0",
                        e + "|" + o + "|SECTION_INSULATOR 1/0 0.0000 km 0/0"),
                progressLines(service.progress(ep, null, CatenaryAssetType.SECTION_INSULATOR, to, null)), "Of a type, from a date on");
        assertEquals(List.of("total 7 checked 2 ratio 0.2857 km 0.120/0.360",
                        e + "|" + t + "|PROFILE 7/2 0.2857 km 0.120/0.360"),
                progressLines(service.progress(ep, track, CatenaryAssetType.PROFILE, to, null)),
                "From a date on: the profile inspected the day after, and the one inspected that day (an inspection only has a date)");
    }

    /**
     * Una obra pequeña para el panel y el mapa: una via con la kilometracion reiniciada, un seccionador en un poste, un
     * aislador que la une con otra y defectos de antes, de dentro y de fuera del periodo, que son los ultimos sesenta dias.
     */
    private record OverviewWork(long packageId, long trackId, long stationId, String suffix, LocalDate from, LocalDate today) {

        MaintenanceMapFilter filter(Long station, Set<CatenaryAssetType> types, Set<DefectSeverity> severities, DefectSituation defects) {
            return new MaintenanceMapFilter(packageId, null, from, today, station, types, null, severities, defects, null, null);
        }

        List<String> named(String... names) {
            return Arrays.stream(names).map(name -> name.replace("*", suffix)).toList();
        }
    }

    private OverviewWork overviewWork() {
        long packageId = System.nanoTime();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        OverviewWork work = new OverviewWork(packageId, packageId + 1, packageId + 3, UUID.randomUUID().toString().substring(0, 8),
                today.minusDays(60), today);
        long otherTrackId = packageId + 2;
        nameRepository.upsert(Kind.EXECUTION_PACKAGE, packageId, "EP6", null, null, 5L);
        nameRepository.upsert(Kind.TRACK, work.trackId(), "TRACK 1", null, packageId, 5L);
        nameRepository.upsert(Kind.TRACK, otherTrackId, "TRACK 2", null, packageId, 5L);
        nameRepository.upsert(Kind.STATION, work.stationId(), "NET", "Netanya", packageId, 5L);

        // En el orden de la via, no en el de su kp: tras el 17+960 empieza otra kilometracion.
        CatenaryAsset first = overviewPole("1", work, work.trackId(), 1, "17900");
        CatenaryAsset second = overviewPole("2", work, work.trackId(), 2, "17960");
        CatenaryAsset third = overviewPole("3", work, work.trackId(), 3, "-60");
        CatenaryAsset fourth = overviewPole("4", work, work.trackId(), 4, "0");
        overviewPole("5", work, otherTrackId, 1, "500");
        CatenaryAsset disconnector = overviewAsset(CatenaryAssetType.DISCONNECTOR, "DS", work, work.trackId(), "17960");
        disconnector.setProfileSourceId(second.getSourceEntityId());
        disconnector.setStationId(work.stationId());
        CatenaryAsset insulator = overviewAsset(CatenaryAssetType.SECTION_INSULATOR, "SI", work, otherTrackId, "510");
        insulator.setConnectedTrackId(work.trackId());
        insulator.setStationId(work.stationId());
        switchRepository.save(CatenaryAssetSwitch.builder().asset(insulator).code("W1").kp(new BigDecimal("-30")).trackId(work.trackId()).build());
        CatenaryAsset section = assetRepository.save(CatenaryAsset.builder().code("OVSEC-" + work.suffix()).name("Section")
                .type(CatenaryAssetType.TRACK_SECTION).executionPackageId(packageId).trackId(work.trackId())
                .startKp(new BigDecimal("17900")).endKp(new BigDecimal("17960")).trackKind(TrackKind.MAIN).build());

        MaintenanceOrder planned = overviewOrder("OV1-" + work.suffix(), section, MaintenanceOrderStatus.PLANNED);
        MaintenanceOrder draft = overviewOrder("OV2-" + work.suffix(), section, MaintenanceOrderStatus.DRAFT);
        progressTask(planned, 1, first, today.minusDays(20).atTime(3, 0).toInstant(ZoneOffset.UTC));
        progressTask(planned, 2, second, null);
        progressTask(planned, 3, disconnector, null);
        progressTask(draft, 1, third, null);
        progressInspection("OV-" + work.suffix(), insulator, work.from());
        progressInspection("OW-" + work.suffix(), fourth, work.from().minusDays(1));

        overviewDefect("C", work, second, DefectSeverity.CRITICAL, today.minusDays(40), null).setStatus(DefectStatus.IN_PROGRESS);
        overviewDefect("D", work, disconnector, DefectSeverity.HIGH, work.from().minusDays(30), today.minusDays(10));
        overviewDefect("I", work, insulator, DefectSeverity.LOW, today.minusDays(3), null);
        overviewDefect("S", work, section, DefectSeverity.MEDIUM, today.minusDays(100), null);
        overviewDefect("OLD", work, first, DefectSeverity.CRITICAL, work.from().minusDays(30), work.from().minusDays(5));
        overviewDefect("X", work, first, DefectSeverity.CRITICAL, today.minusDays(5), null).setStatus(DefectStatus.DISCARDED);
        entityManager.flush();
        entityManager.clear();
        return work;
    }

    private MaintenanceOverviewServiceImpl overviewService() {
        return new MaintenanceOverviewServiceImpl(new MaintenanceOverviewReader(overviewRepository, nameRepository, new ReportProperties("UTC")),
                overviewRepository);
    }

    /**
     * Revisados, el primer poste (su tarea) y el aislador (inspeccionado el primer dia del periodo); en curso, lo de la
     * orden planificada; pendiente, lo del borrador, lo inspeccionado la vispera y lo que nadie ha tocado.
     */
    @Test
    void theDashboardCountsWhatWasCheckedWhatIsUnderwayAndWhatIsPending() {
        OverviewWork work = overviewWork();

        MaintenanceDashboardResponse dashboard = overviewService().dashboard(work.packageId(), null, work.from(), work.today());

        assertEquals("EP6", dashboard.executionPackageName());
        assertEquals("7 = 2 + 2 + 3, 0.2857, km 0.060/0.120", line(dashboard.progress()), "The jump of the kilometrage is not a span");
        assertEquals(List.of("EP6 null 7 = 2 + 2 + 3, 0.2857, km 0.060/0.120, open 3"), dashboard.byPackage().stream().map(MasterDataAssetSyncDataJpaTest::line).toList());
        assertEquals(List.of("EP6 TRACK 1 5 = 1 + 2 + 2, 0.2000, km 0.060/0.120, open 2", "EP6 TRACK 2 2 = 1 + 0 + 1, 0.5000, km 0.000/0.000, open 1"),
                dashboard.byTrack().stream().map(MasterDataAssetSyncDataJpaTest::line).toList());
        assertEquals(List.of("PROFILE 5 = 1 + 1 + 3, 0.2000, km 0.060/0.120", "DISCONNECTOR 1 = 0 + 1 + 0, 0.0000, km 0.000/0.000",
                        "SECTION_INSULATOR 1 = 1 + 0 + 0, 1.0000, km 0.000/0.000"),
                dashboard.byType().stream().map(row -> row.assetType() + " " + line(row.progress())).toList());
    }

    @Test
    void theDashboardOfATrackCountsWhatJoinsItWithAnotherAndAPastPeriodHasNothingUnderway() {
        OverviewWork work = overviewWork();
        MaintenanceOverviewServiceImpl service = overviewService();

        assertEquals("6 = 2 + 2 + 2, 0.3333, km 0.060/0.120", line(service.dashboard(null, work.trackId(), work.from(), work.today()).progress()));

        MaintenanceDashboardResponse past = service.dashboard(work.packageId(), null, work.from().minusDays(40), work.from().minusDays(1));
        assertEquals("7 = 1 + 0 + 6, 0.1429, km 0.000/0.120", line(past.progress()));
        assertEquals(2, past.defects().open(), "As they were at the end of that period");
        assertEquals(1, past.defects().resolved());
        assertThrows(ValidationException.class, () -> service.dashboard(work.packageId(), null, work.today(), work.from()));
    }

    @Test
    void theDashboardTellsTheDefectsThatWereOpenAtSomePointOfThePeriod() {
        OverviewWork work = overviewWork();

        MaintenanceDashboardResponse dashboard = overviewService().dashboard(work.packageId(), null, work.from(), work.today());

        DefectFigures figures = dashboard.defects();
        assertEquals(List.of(2L, 2L, 1L, 3L, 1L), List.of(figures.openAtStart(), figures.detected(), figures.resolved(), figures.open(), figures.beingRepaired()));
        assertEquals(new BigDecimal("0.2500"), figures.resolvedRatio());
        assertEquals(new BigDecimal("80.0"), figures.averageResolutionDays());
        assertNull(figures.averageCriticalResolutionDays(), "No critical one was resolved in the period");
        assertEquals("DEF-C-" + work.suffix(), figures.oldestCritical().code());
        assertEquals(40, figures.oldestCritical().days());
        assertEquals(List.of("CRITICAL 1/0/1", "HIGH 0/1/0", "MEDIUM 0/0/1", "LOW 1/0/1"), dashboard.bySeverity().stream()
                .map(row -> row.severity() + " " + row.detected() + "/" + row.resolved() + "/" + row.open()).toList());
        assertEquals(List.of("UNDER_ONE_WEEK 1", "UNDER_ONE_MONTH 0", "UNDER_THREE_MONTHS 1", "OVER_THREE_MONTHS 1"),
                dashboard.byAge().stream().map(row -> row.age() + " " + row.open()).toList());
        assertEquals(List.of("TRACK 1: 2, 0/1/0/1", "TRACK 2: 1, 1/0/0/0"), dashboard.openTracks().stream().map(row -> row.trackName() + ": " + row.open()
                + ", " + row.low() + "/" + row.medium() + "/" + row.high() + "/" + row.critical()).toList());

        assertEquals(YearMonth.from(work.from()), dashboard.byMonth().getFirst().month());
        assertEquals(YearMonth.from(work.today()), dashboard.byMonth().getLast().month());
        assertEquals(2, dashboard.byMonth().stream().mapToLong(DefectsByMonth::detected).sum());
        assertEquals(1, dashboard.byMonth().stream().mapToLong(DefectsByMonth::resolved).sum());
        assertEquals(3, dashboard.byMonth().getLast().open());
    }

    @Test
    void theMapPlacesEverythingOnThePolesOfItsTrackInTheirPhysicalOrder() {
        OverviewWork work = overviewWork();

        MaintenanceMapResponse map = overviewService().map(MaintenanceMapFilter.of(work.packageId(), null, work.from(), work.today()));

        assertEquals(List.of("TRACK 1", "TRACK 2"), map.tracks().stream().map(MapTrack::trackName).toList());
        assertEquals(new MapFigures(7, 2, 2, 3, 3, 1), map.total());
        assertEquals(map.total(), map.matching(), "Nothing asked for: everything matches");
        MapTrack track = map.tracks().getFirst();
        assertEquals(work.named("1-* CHECKED", "2-* IN_PROGRESS", "3-* PENDING", "4-* PENDING"),
                track.poles().stream().map(pole -> pole.name() + " " + pole.state()).toList(), "Not in the order of its kp");
        assertEquals(2, track.poles().getFirst().cantilevers());
        assertEquals(work.from().minusDays(1), track.poles().getLast().lastCheckedOn(), "Checked the day before the period: it says when");
        assertEquals(work.named("DS-* 1 false", "SI-* 2.500 true"), track.equipment().stream()
                .map(item -> item.name() + " " + item.position() + " " + item.connects()).toList(), "On its pole, and at its turnout of this track");
        assertEquals(track.poles().get(1).id(), track.equipment().getFirst().poleId());
        assertEquals(List.of(new MapStation(work.stationId(), "NET", "Netanya", new BigDecimal("1"), new BigDecimal("2.500"))), track.stations());
        assertEquals(work.named("DEF-S-* 0.000 true 100", "DEF-C-* 1 true 40", "DEF-D-* 1 false 80", "DEF-I-* 2.500 true 3"),
                track.defects().stream().map(defect -> defect.code() + " " + defect.position() + " " + defect.open() + " " + defect.days()).toList());
        assertEquals(1, map.tracks().getLast().equipment().size(), "The insulator is drawn on its two tracks");
    }

    @Test
    void theFiltersOfTheMapSayWhatMatchesAndTakeNothingAway() {
        OverviewWork work = overviewWork();
        MaintenanceOverviewServiceImpl service = overviewService();

        assertEquals(new MapFigures(1, 0, 1, 0, 1, 0),
                service.map(work.filter(null, null, Set.of(DefectSeverity.CRITICAL), DefectSituation.OPEN)).matching());
        assertEquals(new MapFigures(1, 0, 1, 0, 0, 1), service.map(work.filter(null, null, null, DefectSituation.RESOLVED)).matching());
        assertEquals(new MapFigures(1, 1, 0, 0, 1, 0),
                service.map(work.filter(null, Set.of(CatenaryAssetType.SECTION_INSULATOR), null, null)).matching());

        MapTrack ofTheStation = service.map(work.filter(work.stationId(), null, null, null)).tracks().getFirst();
        assertEquals(List.of(false, true, true, false), ofTheStation.poles().stream().map(MapPole::matches).toList(),
                "The poles between the first and the last thing of the station");

        MaintenanceMapResponse byKp = service.map(new MaintenanceMapFilter(work.packageId(), List.of(work.trackId()), work.from(), work.today(),
                null, null, null, null, null, new BigDecimal("17000"), new BigDecimal("17930")));
        assertEquals(1, byKp.tracks().size(), "Only the track asked for");
        assertEquals(List.of(true, false, false, false), byKp.tracks().getFirst().poles().stream().map(MapPole::matches).toList());
    }

    @Test
    void whatIsNotOfAnyTrackIsStillOnTheMapAndInTheDashboard() {
        OverviewWork work = overviewWork();
        CatenaryAsset loose = overviewAsset(CatenaryAssetType.DISCONNECTOR, "ZZ", work, work.trackId(), "0");
        loose.setTrackId(null);
        loose.setStartKp(null);
        loose.setEndKp(null);
        loose.setStationId(work.stationId());
        overviewDefect("Z", work, loose, DefectSeverity.LOW, work.today(), null);
        entityManager.flush();

        MaintenanceOverviewServiceImpl service = overviewService();
        MaintenanceMapResponse map = service.map(MaintenanceMapFilter.of(work.packageId(), null, work.from(), work.today()));

        assertEquals(new MapFigures(8, 2, 2, 4, 4, 1), map.total());
        assertEquals(service.dashboard(work.packageId(), null, work.from(), work.today()).progress().total(), map.total().assets());
        MapTrack withoutTrack = map.tracks().getLast();
        assertNull(withoutTrack.trackId());
        assertEquals("EP6", withoutTrack.executionPackageName());
        assertEquals(work.named("ZZ-*"), withoutTrack.equipment().stream().map(MapEquipment::name).toList());
        assertNull(withoutTrack.equipment().getFirst().position(), "There is no axis to place it on");
        assertEquals(work.named("DEF-Z-*"), withoutTrack.defects().stream().map(MapDefect::code).toList());
    }

    private static String line(ProgressFigures figures) {
        return "%d = %d + %d + %d, %s, km %s/%s".formatted(figures.total(), figures.checked(), figures.inProgress(), figures.pending(),
                figures.ratio(), figures.coveredKm(), figures.totalKm());
    }

    private static String line(ProgressGroup group) {
        return "%s %s %s, open %d".formatted(group.executionPackageName(), group.trackName(), line(group.progress()), group.openDefects());
    }

    private CatenaryAsset overviewPole(String name, OverviewWork work, long trackId, int order, String kp) {
        CatenaryAsset pole = overviewAsset(CatenaryAssetType.PROFILE, name, work, trackId, kp);
        pole.setOrderInTrack(order);
        pole.setCantileverCount(2);
        return pole;
    }

    private CatenaryAsset overviewAsset(CatenaryAssetType type, String name, OverviewWork work, long trackId, String kp) {
        String unique = name + "-" + work.suffix();
        return assetRepository.save(CatenaryAsset.builder().code("OV-" + unique).name(unique).type(type).executionPackageId(work.packageId())
                .trackId(trackId).startKp(new BigDecimal(kp)).endKp(new BigDecimal(kp)).sourceService(SOURCE_SERVICE).sourceEntityId("ov-" + unique).build());
    }

    private MaintenanceOrder overviewOrder(String code, CatenaryAsset section, MaintenanceOrderStatus status) {
        return orderRepository.save(MaintenanceOrder.builder().code(code).title("Preventive").type(MaintenanceOrderType.PREVENTIVE)
                .priority(MaintenancePriority.LOW).status(status).asset(section).trackId(section.getTrackId())
                .executionPackageId(section.getExecutionPackageId()).build());
    }

    private CatenaryDefect overviewDefect(String name, OverviewWork work, CatenaryAsset asset, DefectSeverity severity, LocalDate detectedOn, LocalDate resolvedOn) {
        CatenaryDefect defect = CatenaryDefect.builder().code("DEF-" + name + "-" + work.suffix()).asset(asset).severity(severity)
                .status(resolvedOn == null ? DefectStatus.OPEN : DefectStatus.RESOLVED).description("Defect " + name)
                .detectedAt(detectedOn.atTime(2, 0).toInstant(ZoneOffset.UTC))
                .resolvedAt(resolvedOn == null ? null : resolvedOn.atTime(4, 0).toInstant(ZoneOffset.UTC)).build();
        defect.locateAt(asset);
        return defectRepository.save(defect);
    }

    private CatenaryAsset progressAsset(String code, CatenaryAssetType type, long executionPackageId, long trackId, String kp) {
        return assetRepository.save(CatenaryAsset.builder().code(code).name(code).type(type).executionPackageId(executionPackageId)
                .trackId(trackId).startKp(kp == null ? null : new BigDecimal(kp)).build());
    }

    private void progressTask(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrder order, int sequence, CatenaryAsset asset, Instant completedAt) {
        var task = com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTask.builder().order(order).sequence(sequence).description("Task " + sequence).asset(asset).build();
        if (completedAt != null) {
            task.setStatus(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskStatus.COMPLETED);
            task.setCompletedAt(completedAt);
        }
        taskRepository.save(task);
    }

    private void progressInspection(String code, CatenaryAsset asset, LocalDate date) {
        inspectionRepository.save(com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceInspection.builder().code("INS-PR-" + code).asset(asset).inspectionDate(date)
                .result(com.alejandro.mtomaintenance.infrastructure.persistence.entity.InspectionResult.OK).build());
    }

    /** El informe entero como lineas: los totales y una fila por paquete, via y tipo, en su orden. */
    private static List<String> progressLines(com.alejandro.mtomaintenance.application.dto.report.ProgressReportResponse report) {
        List<String> lines = new java.util.ArrayList<>();
        lines.add("total " + report.totalAssets() + " checked " + report.checkedAssets() + " ratio " + report.completionRatio()
                + " km " + report.coveredKm() + "/" + report.totalKm());
        report.rows().forEach(row -> lines.add(row.executionPackageId() + "|" + row.trackId() + "|" + row.assetType() + " "
                + row.totalAssets() + "/" + row.checkedAssets() + " " + row.completionRatio() + " km " + row.coveredKm() + "/" + row.totalKm()));
        return lines;
    }

    /** El nombre de una via, un paquete o una estacion: el mas nuevo, uno por clase aunque el id se repita, y sin borrarse. */
    @Test
    void theNamesOfPackagesTracksAndStationsAreKeptByTheirWatermarkAndSurviveADeletion() {
        MasterDataEventHandler dispatcher = dispatcher();
        long id = System.nanoTime();
        Map<String, Object> ofThePackage = Map.of("id", 8);
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(id), MasterDataOperation.CREATED,
                Map.of("name", "TRACK 1", "executionPackage", ofThePackage)), new MasterDataEventContext(10L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.EXECUTION_PACKAGE, String.valueOf(id), MasterDataOperation.CREATED,
                Map.of("name", "EP6")), new MasterDataEventContext(11L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.STATION, String.valueOf(id), MasterDataOperation.CREATED,
                Map.of("name", "NET", "fullName", "Netanya", "executionPackage", ofThePackage)), new MasterDataEventContext(12L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(id), MasterDataOperation.UPDATED,
                Map.of("name", "stale", "executionPackage", ofThePackage)), new MasterDataEventContext(9L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(id), MasterDataOperation.UPDATED,
                Map.of("name", " ")), new MasterDataEventContext(13L));
        assertEquals(new InfrastructureNameRepository.InfrastructureName(id, "TRACK 1", null, 8L), nameRepository.findAll(Kind.TRACK).get(id));

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(id), MasterDataOperation.UPDATED,
                Map.of("name", "TRACK 1A")), new MasterDataEventContext(14L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(id), MasterDataOperation.DELETED,
                Map.of()), new MasterDataEventContext(15L));
        assertEquals("TRACK 1A", nameRepository.findAll(Kind.TRACK).get(id).name(), "What was done on it is still told by its name");
        assertEquals("EP6", nameRepository.findAll(Kind.EXECUTION_PACKAGE).get(id).name());
        assertEquals("Netanya", nameRepository.findAll(Kind.STATION).get(id).fullName());
    }

    @Test
    void aLateUpdateIsDiscardedAndADeletionDisablesTheAssetAdvancingTheWatermark() {
        MasterDataEventHandler dispatcher = dispatcher();
        String profileId = String.valueOf(System.nanoTime());

        dispatcher.handle(profileMessage(UUID.randomUUID(), profileId, "13-2.01", "13007.29", MasterDataOperation.CREATED), new MasterDataEventContext(20L));
        dispatcher.handle(profileMessage(UUID.randomUUID(), profileId, "13-2.01 stale", "13007.29", MasterDataOperation.UPDATED), new MasterDataEventContext(19L));
        entityManager.clear();
        assertEquals("13-2.01", asset(profileId).getName());

        dispatcher.handle(profileMessage(UUID.randomUUID(), profileId, "13-2.01", "13007.29", MasterDataOperation.DELETED), new MasterDataEventContext(21L));
        entityManager.clear();
        CatenaryAsset disabled = asset(profileId);
        assertFalse(disabled.getEnabled());
        assertEquals(21L, disabled.getSourceSequenceNumber());
    }

    @Test
    void disconnectorsAndSectionInsulatorsGetTheirOwnAssetsAndATrackDeletionDisablesTheTrack() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        String profileId = "p" + trackId;
        String disconnectorId = "d" + trackId;
        String insulatorId = "s" + trackId;

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.PROFILE, profileId, MasterDataOperation.CREATED,
                Map.of("id", profileId, "profileId", "80-1.04", "kp", 80196.63, "track", Map.of("id", trackId, "executionPackageId", 6))), new MasterDataEventContext(1L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.DISCONNECTOR, disconnectorId, MasterDataOperation.CREATED,
                Map.of("id", disconnectorId, "name", "HSA-NS5", "onLoad", true, "station", Map.of("id", 9, "name", "Herzliya"),
                        "profile", Map.of("id", 77, "profileId", "80-1.04", "kp", 80196.63))), new MasterDataEventContext(1L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.CREATED,
                Map.of("id", insulatorId, "name", "SI-12", "enabled", false, "station", Map.of("id", 9))), new MasterDataEventContext(1L));
        entityManager.clear();

        CatenaryAsset disconnector = asset(disconnectorId);
        assertEquals(CatenaryAssetType.DISCONNECTOR, disconnector.getType());
        assertEquals("DSC-" + disconnectorId, disconnector.getCode());
        assertEquals(9L, disconnector.getStationId());
        assertEquals("77", disconnector.getProfileSourceId());
        assertEquals(0, new BigDecimal("80196.630").compareTo(disconnector.getStartKp()));
        CatenaryAsset insulator = asset(insulatorId);
        assertEquals(CatenaryAssetType.SECTION_INSULATOR, insulator.getType());
        assertFalse(insulator.getEnabled());

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(trackId), MasterDataOperation.DELETED, Map.of("id", trackId)), new MasterDataEventContext(2L));
        entityManager.clear();
        assertFalse(asset(profileId).getEnabled());
        assertTrue(asset(disconnectorId).getEnabled(),
                "Its profile (77) never arrived, so the disconnector has no track to go down with");
    }

    @Test
    void aSectionInsulatorBringsItsSwitchesItsTracksAndAKpRangeThatSpansThem() {
        MasterDataEventHandler dispatcher = dispatcher();
        String insulatorId = "s" + System.nanoTime();

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.CREATED,
                insulatorPayload(insulatorId, List.of(
                        // A proposito en orden INVERSO de kp: start_kp y end_kp tienen que salir
                        // ordenados pase lo que pase, o chk_catenary_asset_kp_range revienta.
                        switchPayload("W41", 110249.0, 12, 4),
                        switchPayload("W31", 110176.0, 9, 3)))), new MasterDataEventContext(1L));
        entityManager.clear();

        CatenaryAsset insulator = asset(insulatorId);
        assertEquals(CatenaryAssetType.SECTION_INSULATOR, insulator.getType());
        assertEquals(SectionInsulatorInstallation.TRACK_CONNECTION, insulator.getInstallationType());
        assertEquals(3L, insulator.getTrackId());
        assertEquals(4L, insulator.getConnectedTrackId());
        assertEquals(0, new BigDecimal("110176.000").compareTo(insulator.getStartKp()));
        assertEquals(0, new BigDecimal("110249.000").compareTo(insulator.getEndKp()));

        List<CatenaryAssetSwitch> switches = switchRepository.findByAssetIdOrderByKpAscCodeAsc(insulator.getId());
        assertEquals(List.of("W31", "W41"), switches.stream().map(CatenaryAssetSwitch::getCode).toList());
        assertEquals(List.of("1:9", "1:12"), switches.stream().map(CatenaryAssetSwitch::turnoutRate).toList());
        assertEquals(List.of(3L, 4L), switches.stream().map(CatenaryAssetSwitch::getTrackId).toList());
    }

    @Test
    void anInsulatorThatLosesASwitchLosesItsRowToo() {
        MasterDataEventHandler dispatcher = dispatcher();
        String insulatorId = "s" + System.nanoTime();

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.CREATED,
                insulatorPayload(insulatorId, List.of(
                        switchPayload("W31", 110176.0, 9, 3),
                        switchPayload("W41", 110249.0, 12, 4)))), new MasterDataEventContext(1L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.UPDATED,
                insulatorPayload(insulatorId, List.of(
                        switchPayload("W31", 110176.0, 9, 3)))), new MasterDataEventContext(2L));
        entityManager.clear();

        UUID assetId = asset(insulatorId).getId();
        assertEquals(List.of("W31"), switchRepository.findByAssetIdOrderByKpAscCodeAsc(assetId).stream()
                .map(CatenaryAssetSwitch::getCode).toList());
    }

    /**
     * Un evento atrasado no toca las agujas. Es la mitad del contrato de la marca de agua que se
     * escapaba: la fila del activo ya estaba protegida por el {@code where} del upsert, pero las
     * agujas se escriben despues, asi que hay que comprobar que tampoco se reescriben.
     */
    @Test
    void aLateEventDoesNotRewriteTheSwitches() {
        MasterDataEventHandler dispatcher = dispatcher();
        String insulatorId = "s" + System.nanoTime();

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.UPDATED,
                insulatorPayload(insulatorId, List.of(
                        switchPayload("W31", 110176.0, 9, 3),
                        switchPayload("W41", 110249.0, 12, 4)))), new MasterDataEventContext(20L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.UPDATED,
                insulatorPayload(insulatorId, List.of(
                        switchPayload("W99", 110900.0, 8, 5)))), new MasterDataEventContext(5L));
        entityManager.clear();

        UUID assetId = asset(insulatorId).getId();
        assertEquals(List.of("W31", "W41"), switchRepository.findByAssetIdOrderByKpAscCodeAsc(assetId).stream()
                .map(CatenaryAssetSwitch::getCode).toList());
    }

    /** Un aislador sin agujas ni vias sigue siendo valido: es el que esta en medio de una via. */
    @Test
    void aSectionInsulatorWithoutSwitchesStillSynchronizes() {
        MasterDataEventHandler dispatcher = dispatcher();
        String insulatorId = "s" + System.nanoTime();

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.CREATED,
                Map.of("id", insulatorId, "name", "B7", "enabled", true, "station", Map.of("id", 9),
                        "installationType", "IN_TRACK", "kp", 110176.0)), new MasterDataEventContext(1L));
        entityManager.clear();

        CatenaryAsset insulator = asset(insulatorId);
        assertEquals(SectionInsulatorInstallation.IN_TRACK, insulator.getInstallationType());
        assertEquals(0, new BigDecimal("110176.000").compareTo(insulator.getStartKp()));
        assertEquals(0, new BigDecimal("110176.000").compareTo(insulator.getEndKp()));
        assertTrue(switchRepository.findByAssetIdOrderByKpAscCodeAsc(insulator.getId()).isEmpty());
    }

    /**
     * El emisor puede mandar un {@code installationType} que este lado no conozca —es un servicio
     * distinto, con su propio ciclo de despliegue—. Eso se guarda como nada, nunca va a la DLQ.
     */
    @Test
    void anUnknownInstallationTypeIsStoredAsNothing() {
        MasterDataEventHandler dispatcher = dispatcher();
        String insulatorId = "s" + System.nanoTime();

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.CREATED,
                Map.of("id", insulatorId, "name", "B7", "enabled", true, "station", Map.of("id", 9),
                        "installationType", "SOMETHING_NEW")), new MasterDataEventContext(1L));
        entityManager.clear();

        assertNull(asset(insulatorId).getInstallationType());
    }

    private static Map<String, Object> insulatorPayload(String insulatorId, List<Map<String, Object>> switches) {
        return Map.of("id", insulatorId, "name", "B7", "enabled", true,
                "station", Map.of("id", 9),
                "installationType", "TRACK_CONNECTION",
                "track", Map.of("id", 3, "name", "TRACK 1"),
                "connectedTrack", Map.of("id", 4, "name", "TRACK 2"),
                "switches", switches);
    }

    private static Map<String, Object> switchPayload(String code, double kp, int denominator, long trackId) {
        return switchPayload(code, kp, denominator, trackId, true);
    }

    private static Map<String, Object> switchPayload(String code, double kp, int denominator, long trackId,
                                                     boolean enabled) {
        return Map.of("code", code, "kp", kp, "turnoutDenominator", denominator,
                "turnoutRate", "1:" + denominator, "trackId", trackId, "enabled", enabled);
    }

    /**
     * Una aguja dada de baja en el origen llega igual en el evento —la coleccion de
     * mto-configuration solo filtra los borrados logicos, no las deshabilitadas— y se guarda
     * marcada, no se descarta: para el equipo no es lo mismo que la aguja no exista a que este
     * fuera de servicio. Sin campo, activa, como el resto del payload.
     */
    @Test
    void aSwitchOutOfServiceIsStoredAsSuchInsteadOfBeingDropped() {
        MasterDataEventHandler dispatcher = dispatcher();
        String insulatorId = "s" + System.nanoTime();

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.CREATED,
                insulatorPayload(insulatorId, List.of(
                        switchPayload("W31", 110176.0, 9, 3, false),
                        switchPayload("W41", 110249.0, 12, 4),
                        // Sin la clave 'enabled': un emisor mas antiguo que no la publicaba.
                        Map.of("code", "W51", "kp", 110300.0, "turnoutDenominator", 8, "trackId", 5)))),
                new MasterDataEventContext(1L));
        entityManager.clear();

        UUID assetId = asset(insulatorId).getId();
        List<CatenaryAssetSwitch> switches = switchRepository.findByAssetIdOrderByKpAscCodeAsc(assetId);

        assertEquals(List.of("W31", "W41", "W51"), switches.stream().map(CatenaryAssetSwitch::getCode).toList());
        assertEquals(List.of(false, true, true), switches.stream().map(CatenaryAssetSwitch::getEnabled).toList());
    }

    @Test
    void aDisconnectorIsActiveUnlessThePayloadSaysOtherwise() {
        MasterDataEventHandler dispatcher = dispatcher();
        String activeId = "d-on-" + System.nanoTime();
        String disabledId = "d-off-" + System.nanoTime();

        // mto-configuration no publica hoy 'enabled' para un seccionador: sin el campo, activo.
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.DISCONNECTOR, activeId, MasterDataOperation.CREATED,
                Map.of("id", activeId, "name", "HSA-NS5", "station", Map.of("id", 9))), new MasterDataEventContext(1L));
        // Y si algun dia lo anade, el handler lo respeta igual que el del aislador de seccion.
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.DISCONNECTOR, disabledId, MasterDataOperation.CREATED,
                Map.of("id", disabledId, "name", "HSA-NS7", "enabled", false, "station", Map.of("id", 9))), new MasterDataEventContext(1L));
        entityManager.clear();

        assertTrue(asset(activeId).getEnabled());
        assertFalse(asset(disabledId).getEnabled());
    }

    @Test
    void aDisconnectorKeepsHowItIsDrivenAndAnUnknownDriveIsStoredAsNothing() {
        MasterDataEventHandler dispatcher = dispatcher();
        long suffix = System.nanoTime();
        String motorId = "d-motor-" + suffix;
        String manualId = "d-manual-" + suffix;
        String unknownId = "d-unknown-" + suffix;
        String withoutId = "d-without-" + suffix;
        dispatcher.handle(withDrive(disconnectorMessage(motorId, suffix), "MOTOR"), new MasterDataEventContext(1L));
        dispatcher.handle(withDrive(disconnectorMessage(manualId, suffix), "manual"), new MasterDataEventContext(1L));
        dispatcher.handle(withDrive(disconnectorMessage(unknownId, suffix), "HYDRAULIC"), new MasterDataEventContext(1L));
        dispatcher.handle(disconnectorMessage(withoutId, suffix), new MasterDataEventContext(1L));
        entityManager.clear();

        assertEquals(DisconnectorDriveType.MOTOR, asset(motorId).getDriveType());
        assertEquals(DisconnectorDriveType.MANUAL, asset(manualId).getDriveType());
        assertNull(asset(unknownId).getDriveType(), "A drive this side does not know is no drive, never the DLQ");
        assertNull(asset(withoutId).getDriveType());

        // Un evento sin el dato (anterior a que se publicara, o porque lo han borrado) lo quita.
        dispatcher.handle(disconnectorMessage(motorId, suffix), new MasterDataEventContext(2L));
        entityManager.clear();
        assertNull(asset(motorId).getDriveType());

        // Ni un perfil ni un aislador llevan accionamiento.
        String profileId = String.valueOf(suffix + 1);
        dispatcher.handle(trackProfileMessage(suffix + 1, suffix, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(3L));
        dispatcher.handle(insulatorOnTrack("si-drive-" + suffix, suffix, null), new MasterDataEventContext(3L));
        entityManager.clear();
        assertNull(asset(profileId).getDriveType());
        assertNull(asset("si-drive-" + suffix).getDriveType());
    }

    @Test
    void aDisconnectorKeepsItsFunctionCodeAsItArrivesAndWithoutOneItHasNone() {
        MasterDataEventHandler dispatcher = dispatcher();
        long suffix = System.nanoTime();
        String valveId = "d-valve-" + suffix;
        String blankId = "d-blank-" + suffix;
        dispatcher.handle(withValue(disconnectorMessage(valveId, suffix), "disconnectorFunction", Map.of("id", 14, "code", " SurgeA ")),
                new MasterDataEventContext(1L));
        dispatcher.handle(withValue(disconnectorMessage(blankId, suffix), "disconnectorFunction", Map.of("id", 15, "code", " ")),
                new MasterDataEventContext(1L));
        entityManager.clear();

        assertEquals("SurgeA", asset(valveId).getDisconnectorFunction(), "The code of mto-configuration, trimmed");
        assertNull(asset(blankId).getDisconnectorFunction(), "A blank code is no function");

        // Un evento sin ella (anterior a que se guardara, o porque la han quitado) la quita.
        dispatcher.handle(disconnectorMessage(valveId, suffix), new MasterDataEventContext(2L));
        entityManager.clear();
        assertNull(asset(valveId).getDisconnectorFunction());
    }

    /** El mismo mensaje con una clave mas en {@code values}, como la publica mto-configuration. */
    private static MasterDataChangedMessage withValue(MasterDataChangedMessage message, String key, Object value) {
        Map<String, Object> values = new HashMap<>(message.data().values());
        values.put(key, value);
        return new MasterDataChangedMessage(message.operationId(), message.referenceId(), message.origin(),
                message.creationDate(), message.eventType(),
                new MasterDataChangedEvent(message.data().entityName(), message.data().entityId(),
                        message.data().operation(), values), message.messageHash());
    }

    /** El mismo mensaje con el accionamiento que publica mto-configuration: {@code MOTOR}, {@code MANUAL} o null. */
    private static MasterDataChangedMessage withDrive(MasterDataChangedMessage message, String driveType) {
        Map<String, Object> values = new HashMap<>(message.data().values());
        values.put("driveType", driveType);
        return new MasterDataChangedMessage(message.operationId(), message.referenceId(), message.origin(),
                message.creationDate(), message.eventType(),
                new MasterDataChangedEvent(message.data().entityName(), message.data().entityId(),
                        message.data().operation(), values), message.messageHash());
    }

    @Test
    void aDisconnectorTakesTheTrackAndPackageOfItsProfileWhicheverArrivesFirst() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        long profileId = trackId + 7;
        String early = "d-early-" + trackId;
        String late = "d-late-" + trackId;

        // El seccionador llega antes que su perfil: mto-configuration no publica su via ni su paquete.
        dispatcher.handle(disconnectorMessage(early, profileId), new MasterDataEventContext(1L));
        entityManager.clear();
        assertNull(asset(early).getTrackId());
        assertNull(asset(early).getExecutionPackageId());

        // Llega el perfil y se los pasa; uno que llega despues los toma al momento.
        dispatcher.handle(trackProfileMessage(profileId, trackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        dispatcher.handle(disconnectorMessage(late, profileId), new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(trackId, asset(early).getTrackId());
        assertEquals(6L, asset(early).getExecutionPackageId());
        assertEquals(trackId, asset(late).getTrackId());
        assertEquals(6L, asset(late).getExecutionPackageId());

        // Un evento del seccionador no se los quita: se vuelven a tomar del perfil.
        dispatcher.handle(disconnectorMessage(early, profileId), new MasterDataEventContext(2L));
        entityManager.clear();
        assertEquals(trackId, asset(early).getTrackId());

        // El perfil cambia de via y de paquete: se lleva a sus seccionadores.
        dispatcher.handle(trackProfileMessage(profileId, trackId + 1, 7L, MasterDataOperation.UPDATED), new MasterDataEventContext(2L));
        entityManager.clear();
        assertEquals(trackId + 1, asset(early).getTrackId());
        assertEquals(7L, asset(early).getExecutionPackageId());
        assertEquals(trackId + 1, asset(late).getTrackId());

        // Ya estan sobre la via, asi que su borrado en origen los desactiva con ella.
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(trackId + 1), MasterDataOperation.DELETED,
                Map.of("id", trackId + 1)), new MasterDataEventContext(3L));
        entityManager.clear();
        assertFalse(asset(early).getEnabled());
        assertFalse(asset(late).getEnabled());
    }

    /**
     * Uno que no esta en un poste (los de portico de subestacion, los de puesta a tierra): desde la
     * V26 de mto-configuration su evento trae su KP y su via, y el paquete es el de su via, como el
     * de un aislador. Y pasar de un poste a ninguno, o al reves, cambia de regla sin dejar restos.
     */
    @Test
    void aDisconnectorWithoutAPoleBringsItsKpAndTrackAndTakesThePackageOfItsTrack() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        long profileId = trackId + 7;
        String early = "d-nopole-early-" + trackId;
        String late = "d-nopole-late-" + trackId;
        String moving = "d-moving-" + trackId;

        dispatcher.handle(poleLessDisconnectorMessage(early, trackId, "98375.500"), new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(0, new BigDecimal("98375.5").compareTo(asset(early).getStartKp()));
        assertEquals(0, new BigDecimal("98375.5").compareTo(asset(early).getEndKp()), "A point, not a range");
        assertEquals(trackId, asset(early).getTrackId());
        assertNull(asset(early).getProfileSourceId());
        assertNull(asset(early).getExecutionPackageId(), "No profile of its track yet");

        // Un perfil de su via le pasa el paquete; uno que llega despues lo toma al momento.
        dispatcher.handle(trackProfileMessage(profileId, trackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        dispatcher.handle(poleLessDisconnectorMessage(late, trackId, "98400"), new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(6L, asset(early).getExecutionPackageId());
        assertEquals(6L, asset(late).getExecutionPackageId());

        // La via pasa a otro paquete: le siguen.
        dispatcher.handle(trackProfileMessage(profileId, trackId, 8L, MasterDataOperation.UPDATED), new MasterDataEventContext(2L));
        entityManager.clear();
        assertEquals(8L, asset(early).getExecutionPackageId());
        assertEquals(8L, asset(late).getExecutionPackageId());

        // En un poste, todo es de su perfil; al dejarlo, su KP y su via, y el paquete de esa via.
        dispatcher.handle(disconnectorMessage(moving, profileId), new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(0, new BigDecimal("80196.63").compareTo(asset(moving).getStartKp()));
        assertEquals(trackId, asset(moving).getTrackId());
        assertEquals(8L, asset(moving).getExecutionPackageId());

        dispatcher.handle(poleLessDisconnectorMessage(moving, trackId + 1, "120"), new MasterDataEventContext(2L));
        entityManager.clear();
        assertNull(asset(moving).getProfileSourceId());
        assertEquals(0, new BigDecimal("120").compareTo(asset(moving).getStartKp()));
        assertEquals(trackId + 1, asset(moving).getTrackId());
        assertNull(asset(moving).getExecutionPackageId(), "No profile on its new track: not the old package");

        // Sin via tampoco hay paquete, y el evento de antes de la V26, sin KP ni via, deja ambos vacios.
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.DISCONNECTOR, moving, MasterDataOperation.UPDATED,
                Map.of("id", moving, "name", "HSA-FP1.1", "station", Map.of("id", 9))), new MasterDataEventContext(3L));
        entityManager.clear();
        assertNull(asset(moving).getTrackId());
        assertNull(asset(moving).getStartKp());
        assertNull(asset(moving).getExecutionPackageId());
    }

    /**
     * Uno que solo tiene estacion (los de los porticos de una subestacion, los de una cochera) es del
     * paquete de ella, que su evento lleva: sin el, no salia al buscar activos por paquete. Es el ultimo
     * recurso: con poste o con via manda el de ellos, tambien si aun no ha llegado, y la via nunca sale
     * de la estacion. Al volver a quedarse solo con la estacion, vuelve a ser del paquete de ella.
     */
    @Test
    void aDisconnectorWithOnlyItsStationIsOfThePackageOfTheStation() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        long profileId = trackId + 7;
        String only = "d-station-only-" + trackId;
        MasterDataChangedMessage stationOnly = message(UUID.randomUUID(), MasterDataEntityNames.DISCONNECTOR, only,
                MasterDataOperation.UPDATED, Map.of("id", only, "name", "PST-F1.1",
                        "station", Map.of("id", 9, "name", "PST", "executionPackageId", 14)));

        dispatcher.handle(stationOnly, new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(14L, asset(only).getExecutionPackageId());
        assertEquals(9L, asset(only).getStationId());
        assertNull(asset(only).getTrackId(), "The station never gives a track");
        assertNull(asset(only).getStartKp());

        // La estacion pasa a otro paquete, y su seccionador se vuelve a publicar con el nuevo.
        dispatcher.handle(withStationPackage(stationOnly, 15L), new MasterDataEventContext(2L));
        entityManager.clear();
        assertEquals(15L, asset(only).getExecutionPackageId());

        // Con via, el paquete es el de ella: ninguno mientras no se sepa, y no el de la estacion.
        dispatcher.handle(withStationPackage(poleLessDisconnectorMessage(only, trackId, "120"), 15L), new MasterDataEventContext(3L));
        entityManager.clear();
        assertNull(asset(only).getExecutionPackageId(), "The package of its track, which is not known yet");
        dispatcher.handle(trackProfileMessage(profileId, trackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(3L));
        entityManager.clear();
        assertEquals(6L, asset(only).getExecutionPackageId());

        // En un poste, el de su perfil.
        dispatcher.handle(withStationPackage(disconnectorMessage(only, profileId), 15L), new MasterDataEventContext(4L));
        entityManager.clear();
        assertEquals(6L, asset(only).getExecutionPackageId());

        dispatcher.handle(stationOnly, new MasterDataEventContext(5L));
        entityManager.clear();
        assertNull(asset(only).getTrackId());
        assertEquals(14L, asset(only).getExecutionPackageId());
    }

    /**
     * mto-configuration deja la estacion del seccionador opcional: uno en plena via, en una zona
     * neutra o en una subestacion llega con {@code station} a null. El activo se queda sin estacion
     * (uno que la tenia la pierde), y su via y su paquete siguen saliendo de su poste o de su via,
     * no de la estacion.
     */
    @Test
    void aDisconnectorWithoutAStationKeepsTheLocationOfItsPoleOrItsTrack() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        long profileId = trackId + 7;
        String onAPole = "d-nostation-" + trackId;
        String poleLess = "d-nostation-free-" + trackId;

        dispatcher.handle(trackProfileMessage(profileId, trackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        dispatcher.handle(disconnectorMessage(onAPole, profileId), new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(9L, asset(onAPole).getStationId());

        dispatcher.handle(withoutStation(disconnectorMessage(onAPole, profileId)), new MasterDataEventContext(2L));
        dispatcher.handle(withoutStation(poleLessDisconnectorMessage(poleLess, trackId, "98375.500")),
                new MasterDataEventContext(1L));
        entityManager.clear();
        assertNull(asset(onAPole).getStationId(), "The one that had a station loses it");
        assertEquals(trackId, asset(onAPole).getTrackId());
        assertEquals(6L, asset(onAPole).getExecutionPackageId());
        assertTrue(asset(onAPole).getEnabled());
        assertNull(asset(poleLess).getStationId());
        assertEquals(trackId, asset(poleLess).getTrackId());
        assertEquals(6L, asset(poleLess).getExecutionPackageId());
        assertTrue(asset(poleLess).getEnabled());
    }

    /**
     * Uno de puesta en paralelo trae desde la V27 de mto-configuration la otra via que une con la
     * suya: va a connected_track_id, la columna de la via conectada del aislador, y su perfil no la
     * toca al pasarle la suya. Un evento sin ella, de antes de la V27 o porque ya no la tiene, la quita.
     */
    @Test
    void aParallelingDisconnectorKeepsItsConnectedTrackOnAPoleOrWithoutOne() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        long otherTrackId = trackId + 1;
        long profileId = trackId + 7;
        String onAPole = "d-pp-" + trackId;
        String poleLess = "d-pp-free-" + trackId;

        dispatcher.handle(trackProfileMessage(profileId, trackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        dispatcher.handle(parallel(disconnectorMessage(onAPole, profileId), otherTrackId), new MasterDataEventContext(1L));
        dispatcher.handle(parallel(poleLessDisconnectorMessage(poleLess, trackId, "98375.500"), otherTrackId),
                new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(trackId, asset(onAPole).getTrackId());
        assertEquals(otherTrackId, asset(onAPole).getConnectedTrackId());
        assertEquals(trackId, asset(poleLess).getTrackId());
        assertEquals(otherTrackId, asset(poleLess).getConnectedTrackId());

        // El perfil vuelve a pasar su via a su seccionador y no le quita la conectada.
        dispatcher.handle(trackProfileMessage(profileId, trackId, 6L, MasterDataOperation.UPDATED), new MasterDataEventContext(2L));
        entityManager.clear();
        assertEquals(otherTrackId, asset(onAPole).getConnectedTrackId());

        dispatcher.handle(disconnectorMessage(onAPole, profileId), new MasterDataEventContext(3L));
        entityManager.clear();
        assertNull(asset(onAPole).getConnectedTrackId());
        assertEquals(trackId, asset(onAPole).getTrackId());
    }

    /**
     * En un haz de vias (talleres, cocheras) un seccionador cuelga a veces del poste de una via y
     * maniobra otra, o une dos que no son la del poste: mto-configuration publica entonces su via
     * tambien con poste. Es la suya (own_track, V14): su perfil le pasa el paquete pero no la pisa, ni
     * al llegar antes o despues ni al cambiar de via, y un evento sin ella vuelve a la del poste.
     */
    @Test
    void aDisconnectorThatSwitchesAnotherTrackThanThatOfItsPoleKeepsItsOwn() {
        MasterDataEventHandler dispatcher = dispatcher();
        long poleTrackId = System.nanoTime();
        long switchedTrackId = poleTrackId + 1;
        long movedTrackId = poleTrackId + 2;
        long profileId = poleTrackId + 7;
        String early = "d-own-early-" + poleTrackId;
        String late = "d-own-late-" + poleTrackId;

        // Llega antes que su perfil: ya tiene su via, y el paquete aun no.
        dispatcher.handle(withTrack(disconnectorMessage(early, profileId), switchedTrackId), new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(switchedTrackId, asset(early).getTrackId());
        assertTrue(asset(early).isOwnTrack());
        assertEquals("" + profileId, asset(early).getProfileSourceId());
        assertNull(asset(early).getExecutionPackageId());

        // El perfil le pasa el paquete y no la via. Uno que llega despues, igual, y une la via del
        // poste con la que maniobra.
        dispatcher.handle(trackProfileMessage(profileId, poleTrackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        dispatcher.handle(parallel(withTrack(disconnectorMessage(late, profileId), switchedTrackId), poleTrackId),
                new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(switchedTrackId, asset(early).getTrackId());
        assertEquals(6L, asset(early).getExecutionPackageId());
        assertEquals(switchedTrackId, asset(late).getTrackId());
        assertEquals(poleTrackId, asset(late).getConnectedTrackId());
        assertEquals(6L, asset(late).getExecutionPackageId());
        assertEquals(0, new BigDecimal("80196.63").compareTo(asset(late).getStartKp()), "Its kp is still that of its pole");

        // El perfil cambia de via y de paquete: el paquete le sigue, la via no.
        dispatcher.handle(trackProfileMessage(profileId, movedTrackId, 7L, MasterDataOperation.UPDATED), new MasterDataEventContext(2L));
        entityManager.clear();
        assertEquals(switchedTrackId, asset(early).getTrackId());
        assertEquals(7L, asset(early).getExecutionPackageId());
        assertEquals(switchedTrackId, asset(late).getTrackId());

        // Un evento sin via es uno que ya maniobra la de su poste: la toma del perfil.
        dispatcher.handle(disconnectorMessage(early, profileId), new MasterDataEventContext(3L));
        entityManager.clear();
        assertFalse(asset(early).isOwnTrack());
        assertEquals(movedTrackId, asset(early).getTrackId());
        assertEquals(7L, asset(early).getExecutionPackageId());
    }

    /**
     * Borrar la via que maniobra lo desactiva, como a todo lo que esta sobre ella; y borrar la de su
     * poste tambien, aunque su track_id sea la otra: sin esa via no queda poste del que colgar.
     */
    @Test
    void aDisconnectorThatSwitchesAnotherTrackGoesDownWithItAndWithTheTrackOfItsPole() {
        MasterDataEventHandler dispatcher = dispatcher();
        long poleTrackId = System.nanoTime();
        long switchedA = poleTrackId + 1;
        long switchedB = poleTrackId + 2;
        long profileId = poleTrackId + 7;
        String first = "d-own-a-" + poleTrackId;
        String second = "d-own-b-" + poleTrackId;

        dispatcher.handle(trackProfileMessage(profileId, poleTrackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        dispatcher.handle(withTrack(disconnectorMessage(first, profileId), switchedA), new MasterDataEventContext(1L));
        dispatcher.handle(withTrack(disconnectorMessage(second, profileId), switchedB), new MasterDataEventContext(1L));

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(switchedA), MasterDataOperation.DELETED,
                Map.of("id", switchedA)), new MasterDataEventContext(2L));
        entityManager.clear();
        assertFalse(asset(first).getEnabled());
        assertTrue(asset(second).getEnabled());
        assertTrue(asset(String.valueOf(profileId)).getEnabled());

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(poleTrackId), MasterDataOperation.DELETED,
                Map.of("id", poleTrackId)), new MasterDataEventContext(3L));
        entityManager.clear();
        assertFalse(asset(String.valueOf(profileId)).getEnabled());
        assertFalse(asset(second).getEnabled(), "Its own track is still there, but not the pole it hangs from");
        assertEquals(3L, asset(second).getSourceSequenceNumber(), "The watermark goes up to the deletion, as on its own track");
        assertEquals(switchedB, asset(second).getTrackId());
    }

    /**
     * Desde su V29 mto-configuration admite varios seccionadores en un poste (en pocos sitios, dos). Cada
     * uno es su activo, con su codigo, su kp del poste y su paquete del perfil: el que no trae via toma la
     * del poste y el que maniobra otra conserva la suya, al llegar y cuando el perfil cambia; y borrar la
     * via del poste baja a los dos con el.
     */
    @Test
    void twoDisconnectorsOnOnePoleAreTwoAssetsAndEachKeepsWhatIsItsOwn() {
        MasterDataEventHandler dispatcher = dispatcher();
        long poleTrackId = System.nanoTime();
        long switchedTrackId = poleTrackId + 1;
        long movedTrackId = poleTrackId + 2;
        long profileId = poleTrackId + 7;
        String plain = "d-two-plain-" + poleTrackId;
        String own = "d-two-own-" + poleTrackId;

        // Llegan despues de su perfil: los dos leen de el su paquete (inherit), y el de la via del poste, su via.
        dispatcher.handle(trackProfileMessage(profileId, poleTrackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        dispatcher.handle(withValue(disconnectorMessage(plain, profileId), "name", "NAT-NS3"), new MasterDataEventContext(1L));
        dispatcher.handle(withValue(withTrack(disconnectorMessage(own, profileId), switchedTrackId), "name", "NAT-NS4"),
                new MasterDataEventContext(1L));
        entityManager.clear();
        CatenaryAsset first = asset(plain);
        CatenaryAsset second = asset(own);
        assertNotEquals(first.getId(), second.getId());
        assertNotEquals(first.getCode(), second.getCode());
        assertEquals(String.valueOf(profileId), first.getProfileSourceId());
        assertEquals(String.valueOf(profileId), second.getProfileSourceId());
        assertEquals(0, first.getStartKp().compareTo(second.getStartKp()), "The kp of their pole, both");
        assertEquals(poleTrackId, first.getTrackId());
        assertFalse(first.isOwnTrack());
        assertEquals(switchedTrackId, second.getTrackId());
        assertTrue(second.isOwnTrack());
        assertEquals(6L, first.getExecutionPackageId());
        assertEquals(6L, second.getExecutionPackageId());

        // El perfil cambia de via y de paquete: los dos lo reciben (propagate), cada uno con lo suyo.
        dispatcher.handle(trackProfileMessage(profileId, movedTrackId, 7L, MasterDataOperation.UPDATED), new MasterDataEventContext(2L));
        entityManager.clear();
        assertEquals(movedTrackId, asset(plain).getTrackId());
        assertEquals(7L, asset(plain).getExecutionPackageId());
        assertEquals(switchedTrackId, asset(own).getTrackId());
        assertEquals(7L, asset(own).getExecutionPackageId());

        // Borrar la via del poste baja el poste y los dos (deactivateByTrack), tambien el que tiene otra via.
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(movedTrackId), MasterDataOperation.DELETED,
                Map.of("id", movedTrackId)), new MasterDataEventContext(3L));
        entityManager.clear();
        assertFalse(asset(String.valueOf(profileId)).getEnabled());
        assertFalse(asset(plain).getEnabled());
        assertFalse(asset(own).getEnabled());
        assertEquals(3L, asset(own).getSourceSequenceNumber());
    }

    @Test
    void aSectionInsulatorTakesThePackageOfTheProfilesOfItsTrackWhicheverArrivesFirst() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        String early = "s-early-" + trackId;
        String late = "s-late-" + trackId;

        dispatcher.handle(insulatorOnTrack(early, trackId, trackId + 1), new MasterDataEventContext(1L));
        entityManager.clear();
        assertNull(asset(early).getExecutionPackageId(), "No profile of its track yet");

        dispatcher.handle(trackProfileMessage(trackId + 11, trackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        // Un perfil de la otra via que conecta no cambia nada: el paquete es el de su via.
        dispatcher.handle(trackProfileMessage(trackId + 12, trackId + 1, 9L, MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        dispatcher.handle(insulatorOnTrack(late, trackId, null), new MasterDataEventContext(1L));
        entityManager.clear();
        assertEquals(6L, asset(early).getExecutionPackageId());
        assertEquals(6L, asset(late).getExecutionPackageId());
        assertEquals(trackId, asset(early).getTrackId(), "The track of an insulator does come in its event");

        // La via pasa a otro paquete: sus perfiles se republican con el, y sus aisladores le siguen.
        dispatcher.handle(trackProfileMessage(trackId + 11, trackId, 8L, MasterDataOperation.UPDATED), new MasterDataEventContext(2L));
        entityManager.clear();
        assertEquals(8L, asset(early).getExecutionPackageId());
        assertEquals(8L, asset(late).getExecutionPackageId());
    }

    @Test
    void aLocalDisableSurvivesEveryMasterDataEventButDoesNotOverrideTheSource() {
        MasterDataEventHandler dispatcher = dispatcher();
        String profileId = String.valueOf(System.nanoTime());
        dispatcher.handle(profileMessage(UUID.randomUUID(), profileId, "12-2.27", "12847.99", MasterDataOperation.CREATED), new MasterDataEventContext(1L));
        entityManager.clear();
        CatenaryAsset asset = asset(profileId);
        asset.disableLocally();
        assetRepository.saveAndFlush(asset);
        entityManager.clear();

        // Un cambio y un republicado (todo UPDATED, con enabled=true) ya no lo reactivan.
        dispatcher.handle(profileMessage(UUID.randomUUID(), profileId, "12-2.27 renamed", "12847.99", MasterDataOperation.UPDATED), new MasterDataEventContext(2L));
        dispatcher.handle(profileMessage(UUID.randomUUID(), profileId, "12-2.27 renamed", "12847.99", MasterDataOperation.UPDATED), new MasterDataEventContext(3L));
        entityManager.clear();
        CatenaryAsset afterEvents = asset(profileId);
        assertEquals("12-2.27 renamed", afterEvents.getName(), "The events still apply");
        assertFalse(afterEvents.getEnabled());
        assertTrue(afterEvents.getEnabledAtSource());
        assertTrue(afterEvents.getDisabledLocally());

        // Reactivado aqui vuelve; borrado en el origen, gana el origen aunque aqui este activo.
        afterEvents.enableLocally();
        assetRepository.saveAndFlush(afterEvents);
        entityManager.clear();
        assertTrue(asset(profileId).getEnabled());
        dispatcher.handle(profileMessage(UUID.randomUUID(), profileId, "12-2.27 renamed", "12847.99", MasterDataOperation.DELETED), new MasterDataEventContext(4L));
        entityManager.clear();
        CatenaryAsset deleted = asset(profileId);
        assertFalse(deleted.getEnabled());
        assertFalse(deleted.getEnabledAtSource());
        assertFalse(deleted.getDisabledLocally());
        deleted.enableLocally();
        assertFalse(deleted.getEnabled(), "Lifting the local decision does not override the source");
    }

    @Test
    void aTrackDeletionAdvancesTheWatermarkOfWhatIsOnItAndDisablesAnOwnSectionLocally() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        long profileId = trackId + 3;
        dispatcher.handle(trackProfileMessage(profileId, trackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(5L));
        CatenaryAsset section = assetRepository.saveAndFlush(CatenaryAsset.builder().code("SEC-DEL-" + trackId).name("Own section")
                .type(CatenaryAssetType.TRACK_SECTION).trackId(trackId).startKp(new BigDecimal("80000.000")).endKp(new BigDecimal("81000.000"))
                .trackKind(TrackKind.MAIN).build());

        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.TRACK, String.valueOf(trackId), MasterDataOperation.DELETED,
                Map.of("id", trackId)), new MasterDataEventContext(10L));
        // Un cambio del perfil anterior al borrado que llega despues: la secuencia es global, asi que se descarta.
        dispatcher.handle(trackProfileMessage(profileId, trackId, 6L, MasterDataOperation.UPDATED), new MasterDataEventContext(7L));
        entityManager.clear();

        CatenaryAsset profile = asset(String.valueOf(profileId));
        assertFalse(profile.getEnabled(), "It used to come back with the next event of the profile");
        assertEquals(10L, profile.getSourceSequenceNumber());
        CatenaryAsset ownSection = assetRepository.findById(section.getId()).orElseThrow();
        assertFalse(ownSection.getEnabled());
        assertTrue(ownSection.getDisabledLocally(), "An own section has no source: disabled here, so a person can bring it back");
        assertNull(ownSection.getEnabledAtSource());
    }

    @Test
    void aCantileverChangeIsRecordedInTheInboxAndTouchesNoAsset() {
        InboxMessageService inbox = new InboxMessageServiceImpl(inboxMessageRepository);
        MasterDataEventHandler dispatcher = dispatcher();
        UUID messageId = UUID.randomUUID();
        long before = assetRepository.count();
        MasterDataChangedMessage cantilever = message(messageId, MasterDataEntityNames.CANTILEVER, "7", MasterDataOperation.UPDATED, Map.of("stagger", "0.20"));

        InboxProcessingResult result = inbox.process(command(messageId, "cantilever", "7"), () -> dispatcher.handle(cantilever, new MasterDataEventContext(10L)));
        entityManager.flush();
        entityManager.clear();

        assertEquals(InboxProcessingResult.PROCESSED, result);
        assertEquals(before, assetRepository.count());

        // Un punto de acceso a la via (V28 de mto-configuration) es de mto-resources: se registra y no toca nada.
        UUID accessId = UUID.randomUUID();
        MasterDataChangedMessage accessPoint = message(accessId, MasterDataEntityNames.TRACK_ACCESS_POINT, "3", MasterDataOperation.CREATED,
                Map.of("id", 3, "name", "PN-12", "track", Map.of("id", 12, "name", "TRACK 1", "executionPackageId", 6)));
        assertEquals(InboxProcessingResult.PROCESSED, inbox.process(command(accessId, MasterDataEntityNames.TRACK_ACCESS_POINT, "3"),
                () -> dispatcher.handle(accessPoint, new MasterDataEventContext(11L))));
        entityManager.flush();
        assertEquals(before, assetRepository.count());
        assertEquals(9, MasterDataEntityNames.PUBLISHED_TODAY.size(), "What mto-configuration publishes today");
    }

    /**
     * En mto-configuration cada entidad tiene su secuencia y las tres empiezan en 1: el perfil 5, el
     * seccionador 5 y el aislador 5 existen a la vez. Son tres activos (V26: la clave lleva el tipo),
     * cada uno con su codigo, su marca de agua y su borrado; antes, el segundo escribia sobre el primero.
     */
    @Test
    void aProfileADisconnectorAndAnInsulatorWithTheSameIdAreThreeAssetsEachWithItsWatermarkAndItsDeletion() {
        MasterDataEventHandler dispatcher = dispatcher();
        long trackId = System.nanoTime();
        long sharedId = trackId + 5;
        String id = String.valueOf(sharedId);
        String onThePole = "d-on-pole-" + trackId;

        dispatcher.handle(trackProfileMessage(sharedId, trackId, 6L, MasterDataOperation.CREATED), new MasterDataEventContext(10L));
        dispatcher.handle(poleLessDisconnectorMessage(id, trackId, "80200.5"), new MasterDataEventContext(20L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, id, MasterDataOperation.CREATED,
                Map.of("id", id, "name", "B7", "enabled", true, "station", Map.of("id", 9), "installationType", "IN_TRACK",
                        "track", Map.of("id", trackId, "name", "TRACK 1"),
                        "switches", List.of(switchPayload("W31", 110176.0, 9, trackId)))), new MasterDataEventContext(30L));
        // Un seccionador que cuelga del poste de ese id: su poste es el perfil, no el seccionador del mismo id.
        dispatcher.handle(disconnectorMessage(onThePole, sharedId), new MasterDataEventContext(31L));
        entityManager.flush();
        entityManager.clear();

        CatenaryAsset profile = asset(CatenaryAssetType.PROFILE, id);
        CatenaryAsset disconnector = asset(CatenaryAssetType.DISCONNECTOR, id);
        CatenaryAsset insulator = asset(CatenaryAssetType.SECTION_INSULATOR, id);
        assertEquals(3, List.of(profile.getId(), disconnector.getId(), insulator.getId()).stream().distinct().count());
        assertEquals("PRF-" + id, profile.getCode());
        assertEquals("P-" + id, profile.getName());
        assertEquals(CatenaryAssetType.PROFILE, profile.getType());
        assertEquals(0, new BigDecimal("80196.630").compareTo(profile.getStartKp()));
        assertEquals("DSC-" + id, disconnector.getCode());
        assertEquals("HSA-FP1.1", disconnector.getName());
        assertEquals(CatenaryAssetType.DISCONNECTOR, disconnector.getType());
        assertEquals(0, new BigDecimal("80200.500").compareTo(disconnector.getStartKp()));
        assertEquals("SIN-" + id, insulator.getCode());
        assertEquals("B7", insulator.getName());
        assertEquals(CatenaryAssetType.SECTION_INSULATOR, insulator.getType());
        assertEquals(SectionInsulatorInstallation.IN_TRACK, insulator.getInstallationType());
        assertEquals(List.of(10L, 20L, 30L),
                List.of(profile.getSourceSequenceNumber(), disconnector.getSourceSequenceNumber(), insulator.getSourceSequenceNumber()));
        assertEquals(6L, disconnector.getExecutionPackageId(), "The package of its track, each by its own key");
        assertEquals(6L, insulator.getExecutionPackageId());
        assertEquals(1, switchRepository.findByAssetIdOrderByKpAscCodeAsc(insulator.getId()).size());
        assertTrue(switchRepository.findByAssetIdOrderByKpAscCodeAsc(profile.getId()).isEmpty());
        assertTrue(switchRepository.findByAssetIdOrderByKpAscCodeAsc(disconnector.getId()).isEmpty());
        assertEquals(trackId, asset(onThePole).getTrackId(), "The track of its pole, the profile of that id");
        assertEquals(6L, asset(onThePole).getExecutionPackageId());

        // La marca de agua es de cada (tipo, id): el 15 es viejo para el seccionador (20) y nuevo para el perfil (10).
        dispatcher.handle(trackProfileMessage(sharedId, trackId, 7L, MasterDataOperation.UPDATED), new MasterDataEventContext(15L));
        dispatcher.handle(withValue(poleLessDisconnectorMessage(id, trackId, "80200.5"), "name", "stale"), new MasterDataEventContext(15L));
        entityManager.clear();
        assertEquals(7L, asset(CatenaryAssetType.PROFILE, id).getExecutionPackageId());
        assertEquals(15L, asset(CatenaryAssetType.PROFILE, id).getSourceSequenceNumber());
        assertEquals("HSA-FP1.1", asset(CatenaryAssetType.DISCONNECTOR, id).getName(), "A late event is still discarded");
        assertEquals(20L, asset(CatenaryAssetType.DISCONNECTOR, id).getSourceSequenceNumber());
        assertEquals(30L, asset(CatenaryAssetType.SECTION_INSULATOR, id).getSourceSequenceNumber());

        // El borrado de uno no toca a los otros dos, y uno tardio se descarta por la marca del suyo.
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.DISCONNECTOR, id, MasterDataOperation.DELETED, Map.of("id", id)),
                new MasterDataEventContext(40L));
        dispatcher.handle(message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, id, MasterDataOperation.DELETED, Map.of("id", id)),
                new MasterDataEventContext(25L));
        entityManager.clear();
        CatenaryAsset deleted = asset(CatenaryAssetType.DISCONNECTOR, id);
        assertFalse(deleted.getEnabled());
        assertFalse(deleted.getEnabledAtSource());
        assertEquals(40L, deleted.getSourceSequenceNumber());
        assertTrue(asset(CatenaryAssetType.PROFILE, id).getEnabled());
        assertEquals(15L, asset(CatenaryAssetType.PROFILE, id).getSourceSequenceNumber());
        assertTrue(asset(CatenaryAssetType.SECTION_INSULATOR, id).getEnabled(), "Its own watermark (30) discards a deletion at 25");
        assertEquals(30L, asset(CatenaryAssetType.SECTION_INSULATOR, id).getSourceSequenceNumber());
        assertTrue(asset(onThePole).getEnabled());

        dispatcher.handle(trackProfileMessage(sharedId, trackId, 7L, MasterDataOperation.DELETED), new MasterDataEventContext(41L));
        entityManager.clear();
        assertFalse(asset(CatenaryAssetType.PROFILE, id).getEnabled());
        assertTrue(asset(CatenaryAssetType.SECTION_INSULATOR, id).getEnabled());
        assertEquals("SIN-" + id, asset(CatenaryAssetType.SECTION_INSULATOR, id).getCode());
    }

    /**
     * El activo de un id del origen, cuando el test solo creo uno con ese id. Con el mismo id en
     * varias entidades, {@link #asset(CatenaryAssetType, String)}: aqui fallaria por no ser unico.
     */
    private CatenaryAsset asset(String sourceEntityId) {
        return entityManager.createQuery(
                        "select asset from CatenaryAsset asset where asset.sourceService = :service and asset.sourceEntityId = :id",
                        CatenaryAsset.class)
                .setParameter("service", SOURCE_SERVICE).setParameter("id", sourceEntityId).getSingleResult();
    }

    private CatenaryAsset asset(CatenaryAssetType type, String sourceEntityId) {
        return assetRepository.findBySourceServiceAndTypeAndSourceEntityId(SOURCE_SERVICE, type, sourceEntityId).orElseThrow();
    }

    /** Un seccionador tal como lo publica mto-configuration: estacion y perfil, sin via ni paquete. */
    private static MasterDataChangedMessage disconnectorMessage(String disconnectorId, long profileId) {
        return message(UUID.randomUUID(), MasterDataEntityNames.DISCONNECTOR, disconnectorId, MasterDataOperation.UPDATED,
                Map.of("id", disconnectorId, "name", "HSA-NS5", "station", Map.of("id", 9),
                        "profile", Map.of("id", profileId, "profileId", "80-1.04", "kp", 80196.63)));
    }

    /**
     * Un seccionador sin poste tal como lo publica mto-configuration desde su V26: su estacion, su KP
     * y su via ({@code {id, name}}), con {@code profile} a null; sin paquete.
     */
    private static MasterDataChangedMessage poleLessDisconnectorMessage(String disconnectorId, long trackId, String kp) {
        Map<String, Object> values = new HashMap<>(Map.of("id", disconnectorId, "name", "HSA-FP1.1", "station", Map.of("id", 9),
                "kp", new BigDecimal(kp), "track", Map.of("id", trackId, "name", "TRACK 1")));
        values.put("profile", null);
        return message(UUID.randomUUID(), MasterDataEntityNames.DISCONNECTOR, disconnectorId, MasterDataOperation.UPDATED, values);
    }

    @Test
    void aTeamOfMtoResourcesAdoptsTheLocalTeamOfItsCodeWithItsCrewAndPackagesAndALateEventUndoesNothing() {
        String code = "T" + (System.nanoTime() % 1_000_000_000L);
        MaintenanceTeam local = MaintenanceTeam.builder().code(code).name("Team " + code).baseName("Rishpon").vehicle("Truck 3").build();
        entityManager.persist(local);
        entityManager.flush();
        UUID localId = local.getId();
        UUID teamId = UUID.randomUUID();
        Map<String, Object> leader = crewMember("TEAM_LEADER");
        Map<String, Object> supervisor = crewMember("SUPERVISOR");
        List<Map<String, Object>> linemen = List.of(crewMember("WORKER"), crewMember("WORKER"));
        IncomingEventHandler handler = new ResourcesTeamHandler(teamRepository, personRepository);

        handler.handle(teamEvent(teamId, code, "Team " + code + " (resources)", leader, supervisor, linemen, List.of(4, 5, 6)),
                resourcesContext(5L));
        handler.handle(teamEvent(teamId, code, "stale", leader, supervisor, linemen.subList(0, 1), List.of(9)), resourcesContext(4L));
        entityManager.flush();
        entityManager.clear();

        MaintenanceTeam adopted = teamRepository.findByCode(code).orElseThrow();
        assertEquals(localId, adopted.getId(), "The local team is adopted, not duplicated: its shifts and orders keep pointing at it");
        assertTrue(adopted.isSynchronized());
        assertEquals(teamId, adopted.getSourceEntityId());
        assertEquals(5L, adopted.getSourceSequenceNumber());
        assertEquals("Team " + code + " (resources)", adopted.getName());
        assertNull(adopted.getBaseName(), "A team of mto-resources has no fixed base: the vehicle parks wherever it can");
        assertEquals("RR-07", adopted.getVehicle());
        assertEquals(leader.get("personId"), adopted.getLeader().getId().toString());
        assertEquals("TEAM_LEADER", adopted.getLeader().getCategory());
        assertEquals(supervisor.get("personId"), adopted.getSupervisor().getId().toString());
        assertEquals(java.util.Set.of(linemen.get(0).get("personId"), linemen.get(1).get("personId")),
                adopted.getMembers().stream().map(member -> member.getId().toString()).collect(java.util.stream.Collectors.toSet()));
        assertEquals(java.util.Set.of(4L, 5L, 6L), adopted.getExecutionPackageIds());

        handler.handle(teamEvent(teamId, code, "Team " + code, leader, supervisor, List.of(linemen.get(0), linemen.get(1), crewMember("WORKER")),
                List.of(4, 5)), resourcesContext(6L));
        entityManager.flush();
        entityManager.clear();
        MaintenanceTeam updated = teamRepository.findByCode(code).orElseThrow();
        assertEquals(3, updated.getMembers().size());
        assertEquals(java.util.Set.of(4L, 5L), updated.getExecutionPackageIds());
    }

    @Test
    void aTeamKeepsItsVehiclesOfMtoResourcesAndAnEventWithoutThemLeavesItsDefaultVehicle() {
        String code = "V" + (System.nanoTime() % 1_000_000_000L);
        UUID teamId = UUID.randomUUID();
        Map<String, Object> leader = crewMember("TEAM_LEADER");
        List<Map<String, Object>> linemen = List.of(crewMember("WORKER"), crewMember("WORKER"));
        IncomingEventHandler handler = new ResourcesTeamHandler(teamRepository, personRepository);

        // Un mto-resources anterior, sin la clave vehicles: su vehiculo por defecto es su unico vehiculo.
        IncomingEvent before = teamEvent(teamId, code, "Team " + code, leader, null, linemen, List.of(4));
        UUID defaultVehicle = UUID.fromString((String) ((Map<?, ?>) before.values().get("defaultVehicle")).get("id"));
        handler.handle(before, resourcesContext(1L));
        entityManager.flush();
        entityManager.clear();
        UUID localId = teamRepository.findByCode(code).orElseThrow().getId();
        List<MaintenanceTeamRepository.TeamVehicleRow> only = teamRepository.findVehicles(List.of(localId));
        assertEquals(List.of(defaultVehicle), only.stream().map(MaintenanceTeamRepository.TeamVehicleRow::getVehicleId).toList());
        assertEquals(List.of(true), only.stream().map(MaintenanceTeamRepository.TeamVehicleRow::getMain).toList());
        assertEquals(List.of("RR-07"), only.stream().map(MaintenanceTeamRepository.TeamVehicleRow::getCode).toList(), "The code the event brought");
        assertEquals(List.of(), teamRepository.findKnownVehicleIds(localId), "The vehicle has not arrived yet: a shift cannot carry it");

        // Con la clave: la lista entera sustituye a la anterior, con su principal.
        UUID van = UUID.randomUUID();
        String vanCode = "VAN-" + van.toString().substring(0, 6);
        IncomingEvent withVehicles = teamEvent(teamId, code, "Team " + code, leader, null, linemen, List.of(4));
        withVehicles.values().put("defaultVehicle", Map.of("id", defaultVehicle.toString(), "code", "RR-07"));
        withVehicles.values().put("vehicles", List.of(
                Map.of("id", defaultVehicle.toString(), "code", "RR-07", "main", true),
                Map.of("id", van.toString(), "code", "old-code", "main", false)));
        handler.handle(withVehicles, resourcesContext(3L));
        // Uno que llega tarde no toca nada, tampoco los vehiculos.
        IncomingEvent late = teamEvent(teamId, code, "stale", leader, null, linemen, List.of(4));
        late.values().put("vehicles", List.of());
        handler.handle(late, resourcesContext(2L));
        // El vehiculo llega: su codigo de la flota manda sobre el que trajo el equipo.
        vehicleRepository.upsertFromResources(van, vanCode, "Van", "VAN", "Van", "ROAD_ONLY", "VAN", true, false, false, 5, "OPERATIONAL",
                true, true, null, null, false, null, null, 1L);
        entityManager.flush();
        entityManager.clear();

        List<MaintenanceTeamRepository.TeamVehicleRow> both = teamRepository.findVehicles(List.of(localId));
        assertEquals(java.util.Set.of(defaultVehicle, van),
                both.stream().map(MaintenanceTeamRepository.TeamVehicleRow::getVehicleId).collect(java.util.stream.Collectors.toSet()));
        assertEquals(java.util.Set.of("RR-07", vanCode),
                both.stream().map(MaintenanceTeamRepository.TeamVehicleRow::getCode).collect(java.util.stream.Collectors.toSet()));
        assertEquals(List.of(defaultVehicle), both.stream().filter(MaintenanceTeamRepository.TeamVehicleRow::getMain)
                .map(MaintenanceTeamRepository.TeamVehicleRow::getVehicleId).toList(), "One main vehicle: the default one");
        assertEquals(List.of(van), teamRepository.findKnownVehicleIds(localId));
        assertEquals("Team " + code, teamRepository.findByCode(code).orElseThrow().getName());

        // Una lista vacia los quita todos.
        IncomingEvent none = teamEvent(teamId, code, "Team " + code, leader, null, linemen, List.of(4));
        none.values().put("vehicles", List.of());
        handler.handle(none, resourcesContext(4L));
        entityManager.flush();
        assertEquals(List.of(), teamRepository.findVehicles(List.of(localId)));
    }

    @Test
    void aPersonKeepsTheUserOfKeycloakAndAnEventWithoutItKeepsTheStoredOne() {
        UUID personId = UUID.randomUUID();
        String code = "PER-" + personId.toString().substring(0, 8);
        IncomingEventHandler people = new ResourcesPersonHandler(personRepository);
        Map<String, Object> event = personValues(code, "Eli Katz", "TEAM_LEADER", true);
        event.put("username", "eli.katz");
        event.put("userId", "6f1b1c8e-0000-4000-8000-0000000000aa");
        event.put("userEnabled", false);

        people.handle(new IncomingEvent("person", personId.toString(), "updated", event), resourcesContext(5L));
        // Un mto-resources anterior no trae las claves: lo demas se aplica y el usuario se queda.
        people.handle(personEvent(personId, code, "Eli Katz (renamed)", "TEAM_LEADER", true), resourcesContext(6L));
        entityManager.flush();
        entityManager.clear();
        CrewPerson kept = personRepository.findById(personId).orElseThrow();
        assertEquals("Eli Katz (renamed)", kept.getFullName());
        assertEquals("6f1b1c8e-0000-4000-8000-0000000000aa", kept.getUserId(), "Without the key the stored user stays");
        assertEquals(Boolean.FALSE, kept.getUserEnabled());

        // Con las claves a null, la persona ya no tiene usuario.
        Map<String, Object> without = personValues(code, "Eli Katz", "TEAM_LEADER", true);
        without.put("userId", null);
        without.put("userEnabled", null);
        people.handle(new IncomingEvent("person", personId.toString(), "updated", without), resourcesContext(7L));
        entityManager.flush();
        entityManager.clear();
        CrewPerson cleared = personRepository.findById(personId).orElseThrow();
        assertNull(cleared.getUserId());
        assertNull(cleared.getUserEnabled());

        // La que llega dentro de un equipo trae su userId; si esta activo lo dira su propio evento.
        Map<String, Object> lineman = crewMember("WORKER");
        lineman.put("userId", "6f1b1c8e-0000-4000-8000-0000000000bb");
        new ResourcesTeamHandler(teamRepository, personRepository).handle(teamEvent(UUID.randomUUID(),
                "U" + (System.nanoTime() % 1_000_000_000L), "Team", crewMember("TEAM_LEADER"), null, List.of(lineman, crewMember("WORKER")),
                List.of()), resourcesContext(3L));
        entityManager.flush();
        entityManager.clear();
        CrewPerson inside = personRepository.findById(UUID.fromString((String) lineman.get("personId"))).orElseThrow();
        assertEquals("6f1b1c8e-0000-4000-8000-0000000000bb", inside.getUserId());
        assertNull(inside.getUserEnabled());
    }

    @Test
    void aConstructionTeamIsNotOfMaintenanceAndIsIgnored() {
        String code = "C" + (System.nanoTime() % 1_000_000_000L);
        Map<String, Object> values = new HashMap<>(teamEvent(UUID.randomUUID(), code, "Construction", crewMember("TEAM_LEADER"), null,
                List.of(crewMember("WORKER"), crewMember("WORKER")), List.of(4)).values());
        values.put("discipline", "CONSTRUCTION");

        new ResourcesTeamHandler(teamRepository, personRepository)
                .handle(new IncomingEvent("team", UUID.randomUUID().toString(), "created", values), resourcesContext(1L));

        assertTrue(teamRepository.findByCode(code).isEmpty());
    }

    @Test
    void aPersonEventOverwritesWhatItsTeamBroughtAndALateOneIsDiscarded() {
        Map<String, Object> lineman = crewMember("WORKER");
        UUID personId = UUID.fromString((String) lineman.get("personId"));
        new ResourcesTeamHandler(teamRepository, personRepository).handle(teamEvent(UUID.randomUUID(),
                "P" + (System.nanoTime() % 1_000_000_000L), "Team", crewMember("TEAM_LEADER"), null, List.of(lineman, crewMember("WORKER")),
                List.of()), resourcesContext(3L));
        IncomingEventHandler people = new ResourcesPersonHandler(personRepository);

        people.handle(personEvent(personId, (String) lineman.get("code"), "Eli Katz", "TEAM_LEADER", true), resourcesContext(2L));
        people.handle(personEvent(personId, (String) lineman.get("code"), "Eli Katz (old)", "WORKER", false), resourcesContext(1L));
        entityManager.flush();
        entityManager.clear();

        var person = personRepository.findById(personId).orElseThrow();
        assertEquals("Eli Katz", person.getFullName(), "The team brought it without a watermark, so its own event overwrites it");
        assertEquals("TEAM_LEADER", person.getCategory());
        assertTrue(person.getActive());
        assertEquals(2L, person.getSourceSequenceNumber());
    }

    @Test
    void aPersonKeepsItsQualificationsWithTheirExpiryAndAnEventWithoutThemKeepsTheStoredOnes() {
        UUID personId = UUID.randomUUID();
        String code = "PER-" + personId.toString().substring(0, 8);
        IncomingEventHandler people = new ResourcesPersonHandler(personRepository);
        Map<String, Object> licence = qualification("LIC-B", "DRIVING_LICENCE", "B", null);
        licence.put("name", "Driving licence B"); // una clave que aqui no se guarda
        Map<String, Object> event = personValues(code, "Eli Katz", "TEAM_LEADER", true);
        event.put("qualifications", List.of(licence, qualification("RAIL-DRIVER", "VEHICLE_OPERATION", null, "2027-03-31")));

        people.handle(new IncomingEvent("person", personId.toString(), "updated", event), resourcesContext(5L));
        entityManager.flush();
        entityManager.clear();
        CrewPerson stored = personRepository.findById(personId).orElseThrow();
        assertEquals(List.of(new CrewPerson.Qualification("LIC-B", "DRIVING_LICENCE", "B", null),
                new CrewPerson.Qualification("RAIL-DRIVER", "VEHICLE_OPERATION", null, LocalDate.of(2027, 3, 31))), stored.getQualifications());

        // Un mto-resources anterior no trae la clave: lo demas se aplica y las cualificaciones se quedan.
        people.handle(personEvent(personId, code, "Eli Katz (renamed)", "TEAM_LEADER", true), resourcesContext(6L));
        // Uno que llega tarde no las vacia.
        Map<String, Object> late = personValues(code, "Eli Katz (old)", "TEAM_LEADER", true);
        late.put("qualifications", List.of());
        people.handle(new IncomingEvent("person", personId.toString(), "updated", late), resourcesContext(4L));
        entityManager.flush();
        entityManager.clear();
        CrewPerson kept = personRepository.findById(personId).orElseThrow();
        assertEquals("Eli Katz (renamed)", kept.getFullName());
        assertEquals(2, kept.getQualifications().size(), "Without the key the stored qualifications stay");
        assertEquals(6L, kept.getSourceSequenceNumber());

        Map<String, Object> none = personValues(code, "Eli Katz (renamed)", "TEAM_LEADER", true);
        none.put("qualifications", List.of());
        people.handle(new IncomingEvent("person", personId.toString(), "updated", none), resourcesContext(7L));
        entityManager.flush();
        entityManager.clear();
        assertEquals(List.of(), personRepository.findById(personId).orElseThrow().getQualifications(), "An empty list empties them");

        Map<String, Object> garbled = personValues(code, "Eli Katz", "TEAM_LEADER", true);
        garbled.put("qualifications", List.of(qualification("RAIL-DRIVER", "VEHICLE_OPERATION", null, "31/03/2027")));
        assertThrows(ValidationException.class, () -> people.handle(new IncomingEvent("person", personId.toString(), "updated", garbled),
                resourcesContext(8L)), "A date that cannot be read is not taken for one that never expires");
    }

    @Test
    void aPersonThatArrivesInsideATeamHasNoQualificationsUntilItsOwnEvent() {
        Map<String, Object> lineman = crewMember("WORKER");
        new ResourcesTeamHandler(teamRepository, personRepository).handle(teamEvent(UUID.randomUUID(),
                "Q" + (System.nanoTime() % 1_000_000_000L), "Team", crewMember("TEAM_LEADER"), null, List.of(lineman, crewMember("WORKER")),
                List.of()), resourcesContext(3L));
        entityManager.flush();
        entityManager.clear();

        assertEquals(List.of(), personRepository.findById(UUID.fromString((String) lineman.get("personId"))).orElseThrow().getQualifications());
    }

    @Test
    void aVehicleKeepsItsDocumentsAndTheQualificationItsDriverNeedsAndAnEventWithoutThemKeepsThem() {
        UUID vehicleId = UUID.randomUUID();
        String code = "RR-" + vehicleId.toString().substring(0, 6);
        IncomingEventHandler vehicles = new ResourcesVehicleHandler(vehicleRepository);
        Map<String, Object> created = vehicleValues(code, "RR-OPERATOR");
        created.put("documents", List.of(document("INSURANCE", "POL-9", "2026-12-31"), document("ROAD_INSPECTION", "ITV-2026-118", "2027-02-28")));

        vehicles.handle(new IncomingEvent("vehicle", vehicleId.toString(), "created", created), resourcesContext(3L));
        entityManager.flush();
        entityManager.clear();
        FleetVehicle stored = vehicleRepository.findById(vehicleId).orElseThrow();
        assertEquals("RR-OPERATOR", stored.getRequiredDriverQualification());
        assertEquals(List.of(new FleetVehicle.Document("INSURANCE", "POL-9", LocalDate.of(2026, 12, 31)),
                new FleetVehicle.Document("ROAD_INSPECTION", "ITV-2026-118", LocalDate.of(2027, 2, 28))), stored.getDocuments());

        // Sin documents ni type.requiredDriverQualification (un mto-resources anterior): se quedan.
        Map<String, Object> older = vehicleValues(code, null);
        ((Map<?, ?>) older.get("type")).remove("requiredDriverQualification");
        older.put("name", "Renamed");
        vehicles.handle(new IncomingEvent("vehicle", vehicleId.toString(), "updated", older), resourcesContext(4L));
        // Uno que llega tarde no los vacia.
        Map<String, Object> late = vehicleValues(code, null);
        late.put("documents", List.of());
        vehicles.handle(new IncomingEvent("vehicle", vehicleId.toString(), "updated", late), resourcesContext(2L));
        entityManager.flush();
        entityManager.clear();
        FleetVehicle kept = vehicleRepository.findById(vehicleId).orElseThrow();
        assertEquals("Renamed", kept.getName());
        assertEquals("RR-OPERATOR", kept.getRequiredDriverQualification());
        assertEquals(2, kept.getDocuments().size());

        // Con la clave a null, su modelo ya no exige nada; con la lista vacia, no tiene documentos.
        Map<String, Object> cleared = vehicleValues(code, null);
        cleared.put("documents", List.of());
        vehicles.handle(new IncomingEvent("vehicle", vehicleId.toString(), "updated", cleared), resourcesContext(5L));
        entityManager.flush();
        entityManager.clear();
        FleetVehicle now = vehicleRepository.findById(vehicleId).orElseThrow();
        assertNull(now.getRequiredDriverQualification());
        assertEquals(List.of(), now.getDocuments());
    }

    @Test
    void aPersonAndAVehicleKeepWhenTheyAreNotAvailableAndTheCapabilitiesOfTheModelAndAnEventWithoutThemKeepsThem() {
        UUID personId = UUID.randomUUID();
        String code = "PER-" + personId.toString().substring(0, 8);
        IncomingEventHandler people = new ResourcesPersonHandler(personRepository);
        Map<String, Object> absent = personValues(code, "Eli Katz", "WORKER", true);
        absent.put("unavailable", List.of(Map.of("from", "2026-11-02", "to", "2026-11-06"), period("2026-12-24", null), Map.of("to", "2027-01-01")));

        people.handle(new IncomingEvent("person", personId.toString(), "updated", absent), resourcesContext(5L));
        people.handle(personEvent(personId, code, "Eli Katz (renamed)", "WORKER", true), resourcesContext(6L));
        entityManager.flush();
        entityManager.clear();
        assertEquals(List.of(new UnavailablePeriod(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 6)),
                        new UnavailablePeriod(LocalDate.of(2026, 12, 24), null)),
                personRepository.findById(personId).orElseThrow().getUnavailable(),
                "Without its from a period is skipped, and an event without the key keeps the stored ones");

        UUID vehicleId = UUID.randomUUID();
        IncomingEventHandler vehicles = new ResourcesVehicleHandler(vehicleRepository);
        Map<String, Object> inRepair = vehicleValues("RR-" + vehicleId.toString().substring(0, 6), null);
        ((Map<String, Object>) inRepair.get("type")).put("capabilities", List.of("EARTHING", "INSULATED_PLATFORM", "TOWING"));
        inRepair.put("unavailable", List.of(period("2026-10-15", null)));
        vehicles.handle(new IncomingEvent("vehicle", vehicleId.toString(), "updated", inRepair), resourcesContext(3L));
        Map<String, Object> older = vehicleValues("RR-" + vehicleId.toString().substring(0, 6), null);
        ((Map<?, ?>) older.get("type")).remove("capabilities");
        vehicles.handle(new IncomingEvent("vehicle", vehicleId.toString(), "updated", older), resourcesContext(4L));
        entityManager.flush();
        entityManager.clear();
        FleetVehicle stored = vehicleRepository.findById(vehicleId).orElseThrow();
        assertEquals(List.of(new UnavailablePeriod(LocalDate.of(2026, 10, 15), null)), stored.getUnavailable());
        assertEquals(List.of("EARTHING", "INSULATED_PLATFORM", "TOWING"), stored.getCapabilities());
        assertTrue(stored.hasCapability("INSULATED_PLATFORM"));
    }

    @Test
    void theScopeOfAPersonIsThePackagesOfTheTeamsHeLeadsSupervisesOrRidesIn() {
        Map<String, Object> leader = crewMember("TEAM_LEADER");
        leader.put("username", "Scope.Leader." + UUID.randomUUID().toString().substring(0, 6));
        Map<String, Object> supervisor = crewMember("SUPERVISOR");
        Map<String, Object> chief = crewMember("CHIEF_SUPERVISOR");
        List<Map<String, Object>> linemen = List.of(crewMember("WORKER"), crewMember("WORKER"));
        IncomingEvent event = teamEvent(UUID.randomUUID(), "S" + (System.nanoTime() % 1_000_000_000L), "Team", leader, supervisor, linemen,
                List.of(14, 15));
        event.values().put("chiefSupervisor", chief);

        new ResourcesTeamHandler(teamRepository, personRepository).handle(event, resourcesContext(2L));
        entityManager.flush();
        entityManager.clear();

        for (Map<String, Object> person : List.of(leader, supervisor, chief, linemen.get(0))) {
            assertEquals(java.util.Set.of(14L, 15L),
                    java.util.Set.copyOf(teamRepository.findExecutionPackageIdsOfPerson(UUID.fromString((String) person.get("personId")))),
                    person.get("category") + " counts");
        }
        assertEquals(List.of(), teamRepository.findExecutionPackageIdsOfPerson(UUID.randomUUID()));
        assertEquals(1, teamRepository.findTeamIdsOfPerson(UUID.fromString((String) chief.get("personId"))).size());
        assertEquals(leader.get("personId"), personRepository.findByUsername(((String) leader.get("username")).toLowerCase()).orElseThrow()
                .getId().toString(), "The username is compared as Keycloak does, without case");
    }

    @Test
    void anInstrumentArrivesAsItsSnapshotAndALateEventIsDiscarded() {
        UUID instrumentId = UUID.randomUUID();
        String code = "EP-" + instrumentId.toString().substring(0, 6).toUpperCase();
        IncomingEventHandler instruments = new ResourcesInstrumentHandler(instrumentRepository);

        instruments.handle(instrumentEvent(instrumentId, "created", code, "2027-01-10", true), resourcesContext(10L));
        instruments.handle(instrumentEvent(instrumentId, "updated", code, "2026-01-10", false), resourcesContext(9L));
        entityManager.flush();
        entityManager.clear();
        MaintenanceInstrument stored = instrumentRepository.findById(instrumentId).orElseThrow();
        assertEquals(code, stored.getCode());
        assertEquals("Earthing pole " + code, stored.getName());
        assertEquals("EARTHING_POLE", stored.getKind());
        assertEquals("SN-" + code, stored.getSerialNumber());
        assertEquals(LocalDate.of(2027, 1, 10), stored.getCalibrationExpiresOn());
        assertTrue(stored.getActive(), "The late event is discarded");
        assertEquals(10L, stored.getSourceSequenceNumber());

        instruments.handle(instrumentEvent(instrumentId, "deactivated", code, null, false), resourcesContext(11L));
        entityManager.flush();
        entityManager.clear();
        MaintenanceInstrument retired = instrumentRepository.findById(instrumentId).orElseThrow();
        assertFalse(retired.getActive());
        assertNull(retired.getCalibrationExpiresOn(), "Without a calibration there is nothing that expires");
    }

    /** El mismo mensaje con {@code station} a null: un seccionador que no es de ninguna estacion. */
    private static MasterDataChangedMessage withoutStation(MasterDataChangedMessage message) {
        Map<String, Object> values = new HashMap<>(message.data().values());
        values.put("station", null);
        return new MasterDataChangedMessage(message.operationId(), message.referenceId(), message.origin(),
                message.creationDate(), message.eventType(),
                new MasterDataChangedEvent(message.data().entityName(), message.data().entityId(),
                        message.data().operation(), values), message.messageHash());
    }

    /** El mismo mensaje con el paquete de su estacion, como lo publica mto-configuration. */
    private static MasterDataChangedMessage withStationPackage(MasterDataChangedMessage message, long executionPackageId) {
        Map<String, Object> values = new HashMap<>(message.data().values());
        values.put("station", Map.of("id", 9, "name", "PST", "executionPackageId", executionPackageId));
        return new MasterDataChangedMessage(message.operationId(), message.referenceId(), message.origin(),
                message.creationDate(), message.eventType(),
                new MasterDataChangedEvent(message.data().entityName(), message.data().entityId(),
                        message.data().operation(), values), message.messageHash());
    }

    /** El mismo mensaje con la otra via que el seccionador pone en paralelo, como desde la V27. */
    private static MasterDataChangedMessage parallel(MasterDataChangedMessage message, long connectedTrackId) {
        Map<String, Object> values = new HashMap<>(message.data().values());
        values.put("connectedTrack", Map.of("id", connectedTrackId, "name", "TRACK 2"));
        return new MasterDataChangedMessage(message.operationId(), message.referenceId(), message.origin(),
                message.creationDate(), message.eventType(),
                new MasterDataChangedEvent(message.data().entityName(), message.data().entityId(),
                        message.data().operation(), values), message.messageHash());
    }

    /**
     * El mismo mensaje con su via aunque este en un poste: la que maniobra cuando no es la del poste,
     * como la publica mto-configuration desde que la admite con poste.
     */
    private static MasterDataChangedMessage withTrack(MasterDataChangedMessage message, long trackId) {
        Map<String, Object> values = new HashMap<>(message.data().values());
        values.put("track", Map.of("id", trackId, "name", "TRACK 3"));
        return new MasterDataChangedMessage(message.operationId(), message.referenceId(), message.origin(),
                message.creationDate(), message.eventType(),
                new MasterDataChangedEvent(message.data().entityName(), message.data().entityId(),
                        message.data().operation(), values), message.messageHash());
    }

    private static MasterDataChangedMessage trackProfileMessage(long profileId, long trackId, long executionPackageId, MasterDataOperation operation) {
        return message(UUID.randomUUID(), MasterDataEntityNames.PROFILE, String.valueOf(profileId), operation,
                Map.of("id", profileId, "profileId", "P-" + profileId, "kp", 80196.63,
                        "track", Map.of("id", trackId, "executionPackageId", executionPackageId)));
    }

    /** Un aislador tal como lo publica mto-configuration: su via y la que conecta, sin paquete. */
    private static MasterDataChangedMessage insulatorOnTrack(String insulatorId, long trackId, Long connectedTrackId) {
        Map<String, Object> values = new HashMap<>(Map.of("id", insulatorId, "name", "SI-12", "station", Map.of("id", 9),
                "track", Map.of("id", trackId)));
        if (connectedTrackId != null) {
            values.put("connectedTrack", Map.of("id", connectedTrackId));
        }
        return message(UUID.randomUUID(), MasterDataEntityNames.SECTION_INSULATOR, insulatorId, MasterDataOperation.UPDATED, values);
    }

    private static IncomingEventContext resourcesContext(long sequenceNumber) {
        return new IncomingEventContext("mto-resources", sequenceNumber, UUID.randomUUID().toString());
    }

    /** Una persona tal como viaja dentro de un equipo de mto-resources. */
    private static Map<String, Object> crewMember(String category) {
        UUID id = UUID.randomUUID();
        Map<String, Object> person = new HashMap<>();
        person.put("personId", id.toString());
        person.put("code", "PER-" + id.toString().substring(0, 8));
        person.put("fullName", "Person " + id.toString().substring(0, 4));
        person.put("username", null);
        person.put("category", category);
        return person;
    }

    private static IncomingEvent teamEvent(UUID teamId, String code, String name, Map<String, Object> leader, Map<String, Object> supervisor,
                                           List<Map<String, Object>> members, List<Integer> executionPackageIds) {
        Map<String, Object> values = new HashMap<>();
        values.put("code", code);
        values.put("name", name);
        values.put("discipline", "MAINTENANCE");
        values.put("active", true);
        values.put("executionPackageIds", executionPackageIds);
        values.put("defaultVehicle", Map.of("id", UUID.randomUUID().toString(), "code", "RR-07"));
        values.put("leader", leader);
        values.put("supervisor", supervisor);
        values.put("members", members);
        return new IncomingEvent("team", teamId.toString(), "updated", values);
    }

    /** Un periodo no disponible como lo publica mto-resources en {@code unavailable}; {@code to} puede ser nulo. */
    private static Map<String, Object> period(String from, String to) {
        Map<String, Object> period = new HashMap<>();
        period.put("from", from);
        period.put("to", to);
        return period;
    }

    /** Una cualificacion como la publica mto-resources en {@code person.*.qualifications}. */
    private static Map<String, Object> qualification(String code, String kind, String drivingLicence, String expiresOn) {
        Map<String, Object> qualification = new HashMap<>();
        qualification.put("code", code);
        qualification.put("kind", kind);
        qualification.put("drivingLicence", drivingLicence);
        qualification.put("expiresOn", expiresOn);
        return qualification;
    }

    private static Map<String, Object> personValues(String code, String fullName, String category, boolean active) {
        return new HashMap<>(personEvent(UUID.randomUUID(), code, fullName, category, active).values());
    }

    /** Un documento como lo publica mto-resources en {@code vehicle.*.documents}. */
    private static Map<String, Object> document(String kind, String reference, String expiresOn) {
        Map<String, Object> document = new HashMap<>();
        document.put("kind", kind);
        document.put("reference", reference);
        document.put("expiresOn", expiresOn);
        return document;
    }

    /** Un vehiculo de un modelo bivial como lo publica mto-resources, con lo que su modelo exige al conductor. */
    private static Map<String, Object> vehicleValues(String code, String requiredDriverQualification) {
        Map<String, Object> type = new HashMap<>();
        type.put("code", "RR-9A");
        type.put("name", "Road-rail 9A");
        type.put("mobility", "ROAD_RAIL");
        type.put("category", "ROAD_RAIL_PLATFORM");
        type.put("selfPropelled", true);
        type.put("portable", false);
        type.put("seats", 5);
        type.put("capabilities", List.of("PLATFORM"));
        type.put("requiredDriverQualification", requiredDriverQualification);
        Map<String, Object> values = new HashMap<>();
        values.put("code", code);
        values.put("name", "Road-rail " + code);
        values.put("type", type);
        values.put("operationalStatus", "OPERATIONAL");
        values.put("available", true);
        values.put("active", true);
        return values;
    }

    /** Un instrumento con las claves de {@code instrument.*} de mto-resources. */
    private static IncomingEvent instrumentEvent(UUID instrumentId, String eventName, String code, String calibrationExpiresOn, boolean active) {
        Map<String, Object> values = new HashMap<>();
        values.put("code", code);
        values.put("name", "Earthing pole " + code);
        values.put("kind", "EARTHING_POLE");
        values.put("serialNumber", "SN-" + code);
        values.put("calibratedOn", calibrationExpiresOn == null ? null : "2026-01-10");
        values.put("calibrationExpiresOn", calibrationExpiresOn);
        values.put("active", active);
        values.put("version", 0);
        values.put("republished", false);
        return new IncomingEvent("instrument", instrumentId.toString(), eventName, values);
    }

    private static IncomingEvent personEvent(UUID personId, String code, String fullName, String category, boolean active) {
        Map<String, Object> values = new HashMap<>();
        values.put("code", code);
        values.put("fullName", fullName);
        values.put("username", null);
        values.put("category", category);
        values.put("active", active);
        return new IncomingEvent("person", personId.toString(), "updated", values);
    }

    private MasterDataEventHandler dispatcher() {
        return new DispatchingMasterDataEventHandler(List.of(
                new ProfileMasterDataHandler(assetRepository, switchRepository),
                new DisconnectorMasterDataHandler(assetRepository, switchRepository),
                new SectionInsulatorMasterDataHandler(assetRepository, switchRepository),
                new TrackMasterDataHandler(assetRepository, new InfrastructureNameSynchronizer(nameRepository)),
                new StationMasterDataHandler(new InfrastructureNameSynchronizer(nameRepository)),
                new ExecutionPackageMasterDataHandler(new InfrastructureNameSynchronizer(nameRepository))));
    }

    private static MasterDataChangedMessage profileMessage(UUID messageId, String profileId, String name, String kp, MasterDataOperation operation) {
        return message(messageId, MasterDataEntityNames.PROFILE, profileId, operation, Map.of(
                "id", profileId, "profileId", name, "kp", new BigDecimal(kp), "orderInTrack", 27,
                "track", Map.of("id", 2, "name", "TRACK 2 RAAN-HER", "enabled", true, "stationIds", List.of(5, 9), "executionPackageId", 6),
                "sectionings", List.of(Map.of("id", 1, "code", "A/S"), Map.of("id", 2, "code", "S/A"))));
    }

    private static MasterDataChangedMessage message(UUID messageId, String entityName, String entityId, MasterDataOperation operation, Map<String, Object> values) {
        return new MasterDataChangedMessage(messageId, entityName + "-" + entityId, SOURCE_SERVICE, Instant.now(),
                "MASTER_DATA_" + entityName.toUpperCase().replace('-', '_') + "_" + operation,
                new MasterDataChangedEvent(entityName, entityId, operation, values), "hash");
    }

    private static InboxMessageCommand command(UUID messageId, String entity, String entityId) {
        return new InboxMessageCommand(messageId.toString(), SOURCE_SERVICE, "MASTER_DATA_" + entity.toUpperCase() + "_CREATED", entity,
                entityId, "mto.master-data.exchange", "mto.master-data." + entity + ".created",
                "mto.maintenance.master-data.queue", "9f2c1b0d", "{\"operationId\":\"" + messageId + "\"}", 10L);
    }

    private InspectionTemplateServiceImpl templateService() {
        return new InspectionTemplateServiceImpl(templateRepository,
                org.mockito.Mockito.mock(com.alejandro.mtomaintenance.application.mapper.InspectionTemplateMapper.class));
    }

    private static com.alejandro.mtomaintenance.application.dto.inspection.InspectionTemplateRequest templateRequest(
            CatenaryAssetType assetType, Integer replacesVersion, String... codes) {
        return new com.alejandro.mtomaintenance.application.dto.inspection.InspectionTemplateRequest(assetType, "Checklist " + List.of(codes),
                java.util.Arrays.stream(codes).map(code -> new com.alejandro.mtomaintenance.application.dto.inspection.InspectionTemplateItemRequest(
                        code, "Point " + code, null, null, null, null)).toList(), replacesVersion);
    }

    /**
     * Las plantillas por la API contra el esquema real (V28): la version nueva sustituye a la activa sin que
     * el indice unico parcial vea dos activas, y la inspeccion que ya existia sigue con sus puntos y con el id
     * de la version de la que los copio.
     */
    @Test
    void aNewTemplateVersionReplacesTheActiveOneAndAnInspectionAlreadyCreatedKeepsItsOwnItems() {
        InspectionTemplateServiceImpl service = templateService();
        var seeded = templateRepository.findFirstByAssetTypeAndActiveTrueOrderByTemplateVersionDesc(CatenaryAssetType.PROFILE).orElseThrow();
        UUID seededId = seeded.getId();
        CatenaryAsset profile = assetRepository.save(CatenaryAsset.builder().code("TPL-" + UUID.randomUUID().toString().substring(0, 8))
                .name("13-2.10").type(CatenaryAssetType.PROFILE).trackId(System.nanoTime()).build());
        var inspection = com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceInspection.builder()
                .code("INS-TPL-" + UUID.randomUUID().toString().substring(0, 8)).asset(profile).inspectionDate(java.time.LocalDate.of(2026, 1, 10))
                .result(com.alejandro.mtomaintenance.infrastructure.persistence.entity.InspectionResult.OK).build();
        inspection.setTemplate(seeded);
        seeded.getItems().forEach(item -> inspection.getItems().add(
                com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceInspectionItem.fromTemplate(inspection, item)));
        UUID inspectionId = inspectionRepository.saveAndFlush(inspection).getId();

        service.create(templateRequest(CatenaryAssetType.PROFILE, 1, "CW_HEIGHT", "NEW_POINT"));
        entityManager.flush();
        entityManager.clear();

        var active = templateRepository.findFirstByAssetTypeAndActiveTrueOrderByTemplateVersionDesc(CatenaryAssetType.PROFILE).orElseThrow();
        assertEquals(2, active.getTemplateVersion());
        assertEquals(List.of("CW_HEIGHT", "NEW_POINT"), active.getItems().stream().map(item -> item.getCode()).toList());
        assertEquals(List.of(1, 2), active.getItems().stream().map(item -> item.getOrderIndex()).toList());
        var previous = templateRepository.findById(seededId).orElseThrow();
        assertFalse(previous.getActive());
        assertEquals(14, previous.getItems().size(), "The previous version keeps its items");
        assertEquals(1L, previous.getVersion(), "Deactivating it bumped its lock_version");
        var kept = inspectionRepository.findById(inspectionId).orElseThrow();
        assertEquals(14, kept.getItems().size(), "The inspection keeps its own copy");
        assertEquals(seededId, kept.getTemplate().getId(), "And points at the version it copied");

        // Quien leyo la 1 como activa llega tarde.
        assertThrows(com.alejandro.mtomaintenance.application.exception.StaleVersionException.class,
                () -> service.create(templateRequest(CatenaryAssetType.PROFILE, 1, "LATE")));

        // Volver a la anterior, y luego dejar el tipo sin plantilla: una inspeccion nueva naceria sin checklist.
        service.patch(seededId, com.alejandro.mtomaintenance.application.dto.common.MergePatch.of(
                new com.alejandro.mtomaintenance.application.dto.inspection.InspectionTemplateUpdateRequest(null, true, 1L)));
        entityManager.flush();
        entityManager.clear();
        assertEquals(seededId, templateRepository.findFirstByAssetTypeAndActiveTrueOrderByTemplateVersionDesc(CatenaryAssetType.PROFILE).orElseThrow().getId());
        assertFalse(templateRepository.findById(active.getId()).orElseThrow().getActive());
        service.patch(seededId, com.alejandro.mtomaintenance.application.dto.common.MergePatch.of(
                new com.alejandro.mtomaintenance.application.dto.inspection.InspectionTemplateUpdateRequest("Retired", false, 2L)));
        entityManager.flush();
        entityManager.clear();
        assertTrue(templateRepository.findFirstByAssetTypeAndActiveTrueOrderByTemplateVersionDesc(CatenaryAssetType.PROFILE).isEmpty());
        assertEquals("Retired", templateRepository.findById(seededId).orElseThrow().getName());
        assertEquals(3, templateRepository.findLastVersion(CatenaryAssetType.PROFILE) + 1, "The next one is 3, whoever is active");
    }

    /**
     * Ocho altas a la vez de la plantilla de un tipo, cada una en su transaccion: se ponen en fila en el
     * cerrojo del tipo, salen las versiones 1 a 8 sin hueco ni repetida, y queda activa una sola, la ultima.
     */
    @Test
    void eightTemplateVersionsOfOneTypeCreatedAtOnceQueueAndLeaveOneActive() throws Exception {
        InspectionTemplateServiceImpl service = templateService();
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        int writers = 8;
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(writers)) {
            List<java.util.concurrent.Future<?>> results = new java.util.ArrayList<>();
            for (int writer = 0; writer < writers; writer++) {
                String code = "POINT_" + writer;
                results.add(pool.submit(() -> {
                    start.await();
                    transaction.executeWithoutResult(status -> service.create(templateRequest(CatenaryAssetType.TRACK_SECTION, null, code)));
                    return null;
                }));
            }
            start.countDown();
            for (var result : results) {
                result.get(60, java.util.concurrent.TimeUnit.SECONDS);
            }

            List<Object[]> rows = transaction.execute(status -> entityManager.createNativeQuery(
                    "select version, active from inspection_template where asset_type = 'TRACK_SECTION' order by version", Object[].class).getResultList());
            assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8), rows.stream().map(row -> ((Number) row[0]).intValue()).toList());
            assertEquals(List.of(8), rows.stream().filter(row -> (Boolean) row[1]).map(row -> ((Number) row[0]).intValue()).toList(),
                    "Only the last version is active");
        } finally {
            // Se confirmaron de verdad: fuera, que otros tests cuentan las tres plantillas sembradas.
            transaction.executeWithoutResult(status -> entityManager.createNativeQuery(
                    "delete from inspection_template where asset_type = 'TRACK_SECTION'").executeUpdate());
        }
    }

    // ---------------------------------------------------------------------------------------
    // Los ejemplos que versionan los emisores, copiados en src/test/resources/contracts/<emisor>/
    // ---------------------------------------------------------------------------------------

    /**
     * Los ejemplos de {@code mto-configuration} (su {@code docs/messaging/examples/}, copiados tal cual
     * en {@code contracts/mto-configuration/}) de las seis entidades que aqui tienen manejador pasan
     * por el camino real: el convertidor del canal, {@code MasterDataEventConsumer}, el inbox y su
     * manejador, hasta la fila. Si el emisor renombra o quita una clave que este servicio lee, el
     * ejemplo que se vuelve a copiar deja de dar estos valores y el cambio de contrato se ve aqui.
     */
    @Test
    void theMasterDataExamplesOfMtoConfigurationGoThroughTheRealConsumerAndLeaveWhatThisServiceReads() {
        deliverMasterData("master-data-profile-updated", "mto.master-data.profile.updated", 100L);
        deliverMasterData("master-data-disconnector-updated", "mto.master-data.disconnector.updated", 101L);
        deliverMasterData("master-data-section-insulator-updated", "mto.master-data.section-insulator.updated", 102L);
        entityManager.flush();
        entityManager.clear();

        CatenaryAsset profile = asset(CatenaryAssetType.PROFILE, "6802");
        assertEquals("PRF-6802", profile.getCode());
        assertEquals("68-2.05", profile.getName(), "profileId");
        assertEquals(52L, profile.getTrackId(), "track.id");
        assertEquals(5L, profile.getExecutionPackageId(), "track.executionPackageId");
        assertEquals(0, new BigDecimal("68205.000").compareTo(profile.getStartKp()), "kp");
        assertEquals(0, new BigDecimal("68205.000").compareTo(profile.getEndKp()));
        assertEquals("NS", profile.getSectioning(), "sectionings[].code");
        assertEquals(5, profile.getOrderInTrack(), "orderInTrack");
        assertEquals(1, profile.getCantileverCount(), "cantilevers[]");
        assertTrue(profile.getEnabled());
        assertEquals(100L, profile.getSourceSequenceNumber());

        CatenaryAsset disconnector = asset(CatenaryAssetType.DISCONNECTOR, "701");
        assertEquals("DSC-701", disconnector.getCode());
        assertEquals("NAT-NS3", disconnector.getName(), "name");
        assertEquals(51L, disconnector.getStationId(), "station.id");
        assertEquals("6802", disconnector.getProfileSourceId(), "profile.id");
        assertEquals(0, new BigDecimal("68205.000").compareTo(disconnector.getStartKp()), "profile.kp");
        assertEquals(53L, disconnector.getConnectedTrackId(), "connectedTrack.id");
        assertEquals(DisconnectorDriveType.MOTOR, disconnector.getDriveType(), "driveType");
        assertEquals("Disc/IO", disconnector.getDisconnectorFunction(), "disconnectorFunction.code");
        assertEquals(52L, disconnector.getTrackId(), "track is null in the event: the one of its profile");
        assertFalse(disconnector.isOwnTrack());
        assertEquals(5L, disconnector.getExecutionPackageId(), "The package of its profile");
        assertTrue(disconnector.getEnabled());

        CatenaryAsset insulator = asset(CatenaryAssetType.SECTION_INSULATOR, "8101");
        assertEquals("SIN-8101", insulator.getCode());
        assertEquals("SI W31-W41", insulator.getName(), "name");
        assertEquals(SectionInsulatorInstallation.TRACK_CONNECTION, insulator.getInstallationType(), "installationType");
        assertEquals(51L, insulator.getStationId(), "station.id");
        assertEquals(52L, insulator.getTrackId(), "track.id");
        assertEquals(53L, insulator.getConnectedTrackId(), "connectedTrack.id");
        assertEquals(0, new BigDecimal("68150.000").compareTo(insulator.getStartKp()), "The lowest kp of its own and its switches");
        assertEquals(0, new BigDecimal("68210.000").compareTo(insulator.getEndKp()), "The highest kp of its own and its switches");
        assertEquals(5L, insulator.getExecutionPackageId(), "The package of the profiles of its track");
        assertTrue(insulator.getEnabled(), "enabled");
        List<CatenaryAssetSwitch> switches = switchRepository.findByAssetIdOrderByKpAscCodeAsc(insulator.getId());
        assertEquals(List.of("W31", "W41"), switches.stream().map(CatenaryAssetSwitch::getCode).toList(), "switches[].code");
        assertEquals(List.of("1:9", "1:12"), switches.stream().map(CatenaryAssetSwitch::turnoutRate).toList(), "switches[].turnoutDenominator");
        assertEquals(List.of(52L, 53L), switches.stream().map(CatenaryAssetSwitch::getTrackId).toList(), "switches[].trackId");
        assertEquals(List.of(true, true), switches.stream().map(CatenaryAssetSwitch::getEnabled).toList(), "switches[].enabled");

        // De un paquete, una via y una estacion solo se lee su nombre: su UPDATED no toca ningun activo.
        deliverMasterData("master-data-track-updated", "mto.master-data.track.updated", 103L);
        deliverMasterData("master-data-station-updated", "mto.master-data.station.updated", 104L);
        deliverMasterData("master-data-execution-package-updated", "mto.master-data.execution-package.updated", 105L);
        entityManager.flush();
        assertEquals(new InfrastructureNameRepository.InfrastructureName(52L, "TRACK 2", null, 5L), nameRepository.findAll(Kind.TRACK).get(52L),
                "name, executionPackage.id");
        assertEquals(new InfrastructureNameRepository.InfrastructureName(51L, "NAT", "Netanya", 5L), nameRepository.findAll(Kind.STATION).get(51L),
                "name, fullName, executionPackage.id");
        assertEquals("EP5", nameRepository.findAll(Kind.EXECUTION_PACKAGE).get(5L).name(), "name");
        entityManager.clear();
        assertTrue(asset(CatenaryAssetType.PROFILE, "6802").getEnabled());
        assertEquals(100L, asset(CatenaryAssetType.PROFILE, "6802").getSourceSequenceNumber());
        assertTrue(asset(CatenaryAssetType.SECTION_INSULATOR, "8101").getEnabled());

        for (String operationId : List.of("9e1f2a3b-4c5d-4e6f-8a7b-0c1d2e3f4a5b", "1b2c3d4e-0005-4000-8000-000000000701",
                "1b2c3d4e-0006-4000-8000-000000008101", "1b2c3d4e-0003-4000-8000-000000000052", "1b2c3d4e-0002-4000-8000-000000000051",
                "1b2c3d4e-0001-4000-8000-000000000005")) {
            assertEquals(InboxMessageStatus.PROCESSED,
                    inboxMessageRepository.findByMessageIdAndSourceService(operationId, SOURCE_SERVICE).orElseThrow().getStatus());
        }
    }

    /**
     * Los ejemplos de {@code mto-resources} (su {@code docs/messaging/examples/}, copiados tal cual en
     * {@code contracts/mto-resources/}) de las cuatro entidades a las que esta atada la cola pasan por
     * el camino real: el convertidor del canal, {@code ResourcesEventConsumer}, el inbox, el
     * despachador y su manejador, hasta la fila. El equipo del ejemplo es el {@code A}, que aqui esta
     * sembrado como local: el evento lo adopta.
     */
    @Test
    void theExamplesOfMtoResourcesGoThroughTheRealConsumerAndLeaveWhatThisServiceReads() {
        UUID localTeamA = teamRepository.findByCode("A").orElseThrow().getId();
        UUID leaderId = UUID.fromString("c0000000-0000-4000-8000-000000000003");
        UUID linemanId = UUID.fromString("c0000000-0000-4000-8000-000000000012");
        UUID vehicleId = UUID.fromString("f0000000-0000-4000-8000-000000000007");
        UUID instrumentId = UUID.fromString("a3000000-0000-4000-8000-000000000012");

        deliverResources("person-created", "mto.resources.person.created", 1L);
        deliverResources("person-updated", "mto.resources.person.updated", 2L);
        deliverResources("team-created", "mto.resources.team.created", 3L);
        deliverResources("team-updated", "mto.resources.team.updated", 4L);
        deliverResources("vehicle-created", "mto.resources.vehicle.created", 5L);
        deliverResources("vehicle-updated", "mto.resources.vehicle.updated", 6L);
        deliverResources("instrument-created", "mto.resources.instrument.created", 7L);
        deliverResources("instrument-updated", "mto.resources.instrument.updated", 8L);
        entityManager.flush();
        entityManager.clear();

        CrewPerson person = personRepository.findById(leaderId).orElseThrow();
        assertEquals("PER-000003", person.getCode(), "code");
        assertEquals("Yossi Cohen", person.getFullName(), "fullName");
        assertEquals("equipo.jefe", person.getUsername(), "username");
        assertEquals("SUPERVISOR", person.getCategory(), "category");
        assertTrue(person.getActive(), "active");
        assertEquals(List.of(new CrewPerson.Qualification("LIC-C", "DRIVING_LICENCE", "C", LocalDate.of(2031, 6, 14)),
                new CrewPerson.Qualification("RAIL-DRIVER", "VEHICLE_OPERATION", null, LocalDate.of(2027, 3, 31))),
                person.getQualifications(), "qualifications[]");
        assertEquals(List.of(new UnavailablePeriod(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 13))), person.getUnavailable(), "unavailable[]");
        assertEquals(2L, person.getSourceSequenceNumber());
        assertEquals("6f1b1c8e-0000-4000-8000-000000000003", person.getUserId(), "userId");
        assertEquals(Boolean.TRUE, person.getUserEnabled(), "userEnabled");

        MaintenanceTeam team = teamRepository.findByCode("A").orElseThrow();
        assertEquals(localTeamA, team.getId(), "The local team A is adopted, not duplicated");
        assertTrue(team.isSynchronized());
        assertEquals(UUID.fromString("d0000000-0000-4000-8000-000000000003"), team.getSourceEntityId());
        assertEquals("Team A", team.getName(), "name");
        assertTrue(team.getActive(), "active");
        assertEquals("RR-07", team.getVehicle(), "defaultVehicle.code");
        assertEquals(vehicleId, team.getDefaultVehicleId(), "defaultVehicle.id");
        assertEquals(leaderId, team.getLeader().getId(), "leader.personId");
        assertEquals(UUID.fromString("c0000000-0000-4000-8000-000000000002"), team.getSupervisor().getId(), "supervisor.personId");
        assertEquals("c0000000-0000-4000-8000-000000000001", String.valueOf(entityManager.createNativeQuery(
                "select chief_supervisor_person_id from maintenance_team where id = :id").setParameter("id", localTeamA).getSingleResult()),
                "chiefSupervisor.personId");
        assertEquals(java.util.Set.of("PER-000010", "PER-000011", "PER-000012", "PER-000013"),
                team.getMembers().stream().map(CrewPerson::getCode).collect(java.util.stream.Collectors.toSet()), "members[]");
        assertEquals(java.util.Set.of(4L, 5L, 6L), team.getExecutionPackageIds(), "executionPackageIds");
        assertEquals(4L, team.getSourceSequenceNumber());
        // vehicles[]: los dos del equipo, por codigo, con el principal; el que no ha llegado lleva el codigo del evento.
        List<MaintenanceTeamRepository.TeamVehicleRow> teamVehicles = teamRepository.findVehicles(List.of(localTeamA));
        assertEquals(List.of("RR-07", "VAN-02"), teamVehicles.stream().map(MaintenanceTeamRepository.TeamVehicleRow::getCode).toList(), "vehicles[].code");
        assertEquals(List.of(vehicleId, UUID.fromString("f0000000-0000-4000-8000-000000000002")),
                teamVehicles.stream().map(MaintenanceTeamRepository.TeamVehicleRow::getVehicleId).toList(), "vehicles[].id");
        assertEquals(List.of(true, false), teamVehicles.stream().map(MaintenanceTeamRepository.TeamVehicleRow::getMain).toList(), "vehicles[].main");
        assertEquals(List.of(vehicleId), teamRepository.findKnownVehicleIds(localTeamA), "Only the vehicle that has arrived can go in a shift");
        CrewPerson supervisor = personRepository.findById(UUID.fromString("c0000000-0000-4000-8000-000000000002")).orElseThrow();
        assertEquals("Dana Mizrahi", supervisor.getFullName(), "A person that arrives inside the team is inserted as it travels there");
        assertEquals("equipo.supervisor", supervisor.getUsername());
        assertEquals("SUPERVISOR", supervisor.getCategory());
        assertEquals("6f1b1c8e-0000-4000-8000-000000000002", supervisor.getUserId(), "supervisor.userId");
        assertNull(supervisor.getUserEnabled(), "A team does not say whether the user is enabled: its own event will");

        FleetVehicle vehicle = vehicleRepository.findById(vehicleId).orElseThrow();
        assertEquals("RR-07", vehicle.getCode(), "code");
        assertEquals("Unimog 7", vehicle.getName(), "name");
        assertEquals("UNIMOG-RR", vehicle.getTypeCode(), "type.code");
        assertEquals("Unimog road-rail", vehicle.getTypeName(), "type.name");
        assertEquals("ROAD_RAIL", vehicle.getMobility(), "type.mobility");
        assertEquals("ROAD_RAIL_TRUCK", vehicle.getCategory(), "type.category");
        assertTrue(vehicle.getSelfPropelled(), "type.selfPropelled");
        assertFalse(vehicle.getPortable(), "type.portable");
        assertTrue(vehicle.getTowing(), "type.capabilities contains TOWING");
        assertEquals(7, vehicle.getSeats(), "type.seats");
        assertEquals("RR-OPERATOR", vehicle.getRequiredDriverQualification(), "type.requiredDriverQualification");
        assertEquals(List.of("CRANE", "CREW_CABIN", "TOWING"), vehicle.getCapabilities(), "type.capabilities");
        assertEquals("UNDER_REPAIR", vehicle.getOperationalStatus(), "operationalStatus");
        assertFalse(vehicle.getAvailable(), "available");
        assertTrue(vehicle.getActive(), "active");
        assertEquals(List.of(new FleetVehicle.Document("INSURANCE", "POL-55120", LocalDate.of(2026, 12, 31)),
                new FleetVehicle.Document("ROAD_INSPECTION", "ITV-2026-118", LocalDate.of(2027, 2, 28))), vehicle.getDocuments(), "documents[]");
        assertEquals(List.of(new UnavailablePeriod(LocalDate.of(2026, 10, 16), null),
                new UnavailablePeriod(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3))), vehicle.getUnavailable(), "unavailable[]");

        MaintenanceInstrument instrument = instrumentRepository.findById(instrumentId).orElseThrow();
        assertEquals("PT-012", instrument.getCode(), "code");
        assertEquals("Earthing pole 25 kV", instrument.getName(), "name");
        assertEquals("EARTHING_POLE", instrument.getKind(), "kind");
        assertEquals("EP25-88412", instrument.getSerialNumber(), "serialNumber");
        assertEquals(LocalDate.of(2028, 3, 24), instrument.getCalibrationExpiresOn(), "calibrationExpiresOn");
        assertTrue(instrument.getActive(), "active");

        // Las bajas: el mismo upsert con active a false.
        deliverResources("person-deactivated", "mto.resources.person.deactivated", 9L);
        deliverResources("team-deactivated", "mto.resources.team.deactivated", 10L);
        deliverResources("vehicle-deactivated", "mto.resources.vehicle.deactivated", 11L);
        deliverResources("instrument-deactivated", "mto.resources.instrument.deactivated", 12L);
        entityManager.flush();
        entityManager.clear();

        CrewPerson lineman = personRepository.findById(linemanId).orElseThrow();
        assertEquals("Avi Levi", lineman.getFullName());
        assertFalse(lineman.getActive(), "active");
        assertEquals(List.of(new CrewPerson.Qualification("LIC-B", "DRIVING_LICENCE", "B", null)), lineman.getQualifications());
        MaintenanceTeam retired = teamRepository.findByCode("A").orElseThrow();
        assertFalse(retired.getActive(), "active");
        assertTrue(retired.getMembers().isEmpty(), "A deactivated team releases its linemen");
        FleetVehicle retiredVehicle = vehicleRepository.findById(vehicleId).orElseThrow();
        assertFalse(retiredVehicle.getActive(), "active");
        assertFalse(retiredVehicle.getAvailable(), "available");
        assertEquals("OPERATIONAL", retiredVehicle.getOperationalStatus());
        MaintenanceInstrument retiredInstrument = instrumentRepository.findById(instrumentId).orElseThrow();
        assertFalse(retiredInstrument.getActive(), "active");
        assertEquals(LocalDate.of(2027, 3, 31), retiredInstrument.getCalibrationExpiresOn());

        for (int number = 1; number <= 12; number++) {
            String operationId = "b0000000-0000-4000-8000-0000000000" + String.format("%02d", number);
            assertEquals(InboxMessageStatus.PROCESSED,
                    inboxMessageRepository.findByMessageIdAndSourceService(operationId, "mto-resources").orElseThrow().getStatus());
        }
    }

    /** Un ejemplo de {@code mto-configuration}, de sus bytes a la fila, por el consumidor real. */
    private void deliverMasterData(String example, String routingKey, long sequenceNumber) {
        Message raw = contract("mto-configuration", example, "mto.master-data.exchange", routingKey,
                "mto.maintenance.master-data.queue", sequenceNumber);
        MasterDataChangedMessage message = (MasterDataChangedMessage) convert(raw, MasterDataChangedMessage.class);
        new MasterDataEventConsumer(
                new IdempotentMasterDataEventProcessor(new InboxMessageServiceImpl(inboxMessageRepository), dispatcher()),
                NO_SIGNATURE_CHECK).onMasterDataChanged(message, raw);
    }

    /** Un ejemplo de {@code mto-resources}, de sus bytes a la fila, por el consumidor real. */
    private void deliverResources(String example, String routingKey, long sequenceNumber) {
        Message raw = contract("mto-resources", example, "mto.resources.exchange", routingKey,
                "mto.maintenance.resources.queue", sequenceNumber);
        IncomingEventMessage message = (IncomingEventMessage) convert(raw, IncomingEventMessage.class);
        DispatchingIncomingEventHandler dispatcher = new DispatchingIncomingEventHandler(List.of(
                new ResourcesPersonHandler(personRepository), new ResourcesTeamHandler(teamRepository, personRepository),
                new ResourcesVehicleHandler(vehicleRepository), new ResourcesInstrumentHandler(instrumentRepository)));
        new ResourcesEventConsumer(
                new IdempotentIncomingEventProcessor(new InboxMessageServiceImpl(inboxMessageRepository), dispatcher),
                NO_SIGNATURE_CHECK).onResourcesEvent(message, raw);
    }

    private static final MessagePayloadSignatureVerifier NO_SIGNATURE_CHECK =
            new MessagePayloadSignatureVerifier(new MessageSignatureProperties(null, MessageSignatureMode.DISABLED));

    /** El fichero copiado tal cual, como lo dejaria el broker: sus bytes y las cabeceras del outbox del emisor. */
    private static Message contract(String producer, String example, String exchange, String routingKey, String queue, long sequenceNumber) {
        byte[] body;
        try (InputStream json = MasterDataAssetSyncDataJpaTest.class.getResourceAsStream("/contracts/" + producer + "/" + example + ".json")) {
            body = Objects.requireNonNull(json, "contracts/" + producer + "/" + example + ".json").readAllBytes();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setContentEncoding(StandardCharsets.UTF_8.name());
        properties.setReceivedExchange(exchange);
        properties.setReceivedRoutingKey(routingKey);
        properties.setConsumerQueue(queue);
        properties.setHeader(MasterDataMessageHeaders.SEQUENCE_NUMBER, sequenceNumber);
        return MessageBuilder.withBody(body).andProperties(properties).build();
    }

    /** Con el convertidor del canal y el tipo del metodo anotado, que es lo que hace el contenedor. */
    private static Object convert(Message raw, Class<?> envelope) {
        raw.getMessageProperties().setInferredArgumentType(envelope);
        return new RabbitMqConfiguration(
                new MasterDataRabbitProperties(null, null, null, null, null, null), new MaintenanceEventsProperties(null),
                new ResourcesRabbitProperties(null, null, null, null, null, null), new ConsumerQueueProperties(null, null))
                .masterDataMessageConverter(JsonMapper.builder().build()).fromMessage(raw);
    }
}
