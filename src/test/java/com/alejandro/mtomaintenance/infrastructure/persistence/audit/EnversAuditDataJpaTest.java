package com.alejandro.mtomaintenance.infrastructure.persistence.audit;

import com.alejandro.mtomaintenance.configuration.JpaAuditingConfiguration;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryDefect;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.InspectionResult;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.InspectionTemplate;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceInspection;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceInspectionItem;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceMaterialUsage;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrder;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenancePriority;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTask;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.TrackKind;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryAssetRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CrewPerson;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.FleetVehicle;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceInstrument;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceShift;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceShiftVehicle;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.PossessionType;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CrewPersonRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.FleetVehicleRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceInstrumentRepository;
import com.alejandro.mtomaintenance.support.PostgreSQLTestContainer;
import org.hibernate.envers.RevisionType;
import jakarta.persistence.EntityManager;
import org.hibernate.envers.AuditReader;
import org.hibernate.envers.AuditReaderFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Historial de cambios de punta a punta. Desactiva la transaccion del test a proposito: Envers
 * escribe al completar la transaccion, no al hacer flush, y un slice test con rollback no registraria
 * nada y pareceria que Envers esta roto.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(FlywayAutoConfiguration.class)
@Import(JpaAuditingConfiguration.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class EnversAuditDataJpaTest extends PostgreSQLTestContainer {

    @DynamicPropertySource
    static void postgreSQLProperties(DynamicPropertyRegistry registry) {
        registerPostgreSQLProperties(registry);
    }

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CatenaryAssetRepository assetRepository;

    @Autowired
    private CrewPersonRepository personRepository;

    @Autowired
    private FleetVehicleRepository vehicleRepository;

    @Autowired
    private MaintenanceInstrumentRepository instrumentRepository;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void updatingAnOrderRecordsARevisionWithTheAuthenticatedUsername() {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
                Jwt.withTokenValue("token").header("alg", "none").subject("user-1").claim("preferred_username", "alejandro").build(),
                AuthorityUtils.createAuthorityList("ROLE_MAINTENANCE_WRITE")));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID orderId = inTransaction(em -> {
            CatenaryAsset asset = CatenaryAsset.builder().code("SEC-AUD-" + suffix).name("Section").type(CatenaryAssetType.TRACK_SECTION)
                    .trackId(2L).startKp(new BigDecimal("100.000")).endKp(new BigDecimal("200.000")).trackKind(TrackKind.MAIN).build();
            em.persist(asset);
            MaintenanceOrder order = MaintenanceOrder.builder().code("MO-AUD-" + suffix).title("Before").type(MaintenanceOrderType.CORRECTIVE)
                    .priority(MaintenancePriority.LOW).asset(asset).build();
            em.persist(order);
            return order.getId();
        });

        inTransaction(em -> {
            MaintenanceOrder order = em.find(MaintenanceOrder.class, orderId);
            order.setTitle("After");
            order.setPriority(MaintenancePriority.HIGH);
            return null;
        });

        List<Number> revisions = reading(reader -> reader.getRevisions(MaintenanceOrder.class, orderId));
        assertEquals(2, revisions.size());
        assertEquals("Before", reading(reader -> reader.find(MaintenanceOrder.class, orderId, revisions.get(0))).getTitle());
        MaintenanceOrder current = reading(reader -> reader.find(MaintenanceOrder.class, orderId, revisions.get(1)));
        assertEquals("After", current.getTitle());
        assertEquals(MaintenancePriority.HIGH, current.getPriority());
        AuditRevision revision = reading(reader -> reader.findRevision(AuditRevision.class, revisions.get(1)));
        assertEquals("alejandro", revision.getUsername());
    }

    @Test
    void theStatusHistoryAndTheCataloguesHaveNoAuditTwinsWhileTheAuditedTablesDo() {
        List<String> tables = inTransaction(em -> em.createNativeQuery(
                "select table_name from information_schema.tables where table_schema = 'public' and table_name like '%_aud'", String.class).getResultList());

        assertTrue(tables.containsAll(List.of("catenary_asset_aud", "maintenance_order_aud", "maintenance_task_aud", "maintenance_shift_aud",
                "maintenance_inspection_aud", "catenary_defect_aud", "maintenance_material_usage_aud", "maintenance_task_task_type_aud",
                "maintenance_shift_track_aud", "maintenance_shift_disconnector_aud", "maintenance_shift_vehicle_aud",
                "maintenance_shift_lineman_aud", "maintenance_shift_instrument_aud")));
        assertFalse(tables.contains("crew_person_aud"), "A snapshot of mto-resources written only with native SQL");
        assertFalse(tables.contains("fleet_vehicle_aud"));
        assertFalse(tables.contains("maintenance_instrument_aud"));
        assertFalse(tables.contains("maintenance_status_history_aud"));
        assertFalse(tables.contains("maintenance_task_type_aud"));
        assertFalse(tables.contains("inbox_message_aud"));
    }

    @Test
    void theCrewAndTheVehiclesOfAShiftAreInItsHistoryAndWhereAVehicleWasLeftHasItsOwnRevision() {
        // La dotacion y el vehiculo llegan de mto-resources por SQL nativo, sin revision: se leen como estan.
        UUID leaderId = UUID.randomUUID();
        UUID linemanA = UUID.randomUUID();
        UUID linemanB = UUID.randomUUID();
        UUID vehicleId = UUID.randomUUID();
        inTransaction(em -> {
            personRepository.upsertFromResources(leaderId, "PER-" + leaderId.toString().substring(0, 8), "Yossi Cohen", "equipo.jefe", false, null, null, "TEAM_LEADER", true, null, null, 1L);
            personRepository.upsertFromResources(linemanA, "PER-" + linemanA.toString().substring(0, 8), "Eli Katz", null, false, null, null, "WORKER", true, null, null, 1L);
            personRepository.upsertFromResources(linemanB, "PER-" + linemanB.toString().substring(0, 8), "Noam Biton", null, false, null, null, "WORKER", true, null, null, 1L);
            vehicleRepository.upsertFromResources(vehicleId, "DR-" + vehicleId.toString().substring(0, 6), "Tower car", "MTW", "Plasser MTW",
                    "RAIL_ONLY", "CATENARY_TOWER_CAR", true, false, true, 8, "OPERATIONAL", true, true, null, null, false, null, null, 1L);
            return null;
        });
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID shiftId = inTransaction(em -> {
            MaintenanceShift shift = MaintenanceShift.builder().code("SH-AUD-" + suffix).shiftDate(LocalDate.of(2026, 10, 16))
                    .possessionType(PossessionType.FULL).trackIds(new java.util.LinkedHashSet<>(List.of(2L))).build();
            shift.setTeamLeader(em.find(CrewPerson.class, leaderId));
            shift.getLinemen().add(em.find(CrewPerson.class, linemanA));
            shift.getLinemen().add(em.find(CrewPerson.class, linemanB));
            shift.getVehicles().add(MaintenanceShiftVehicle.of(shift, em.find(FleetVehicle.class, vehicleId)));
            CatenaryAsset disconnector = CatenaryAsset.builder().code("DSC-AUD-" + suffix).name("HSA-NS5").type(CatenaryAssetType.DISCONNECTOR)
                    .trackId(2L).build();
            em.persist(disconnector);
            shift.getBlockingDisconnectorIds().add(disconnector.getId());
            em.persist(shift);
            return shift.getId();
        });
        UUID shiftVehicleId = inTransaction(em -> {
            MaintenanceShiftVehicle vehicle = em.find(MaintenanceShift.class, shiftId).getVehicles().getFirst();
            vehicle.setParkingTrackId(31L);
            vehicle.setParkingKp(new BigDecimal("4.250"));
            return vehicle.getId();
        });

        List<Number> shiftRevisions = reading(reader -> reader.getRevisions(MaintenanceShift.class, shiftId));
        assertEquals(1, shiftRevisions.size(), "Parking a vehicle changes the vehicle line, not the shift");
        List<Object> crewAtFirst = reading(reader -> {
            MaintenanceShift first = reader.find(MaintenanceShift.class, shiftId, shiftRevisions.getFirst());
            return List.of(first.getTeamLeader().getFullName(), first.getLinemen().size(), first.getVehicles().size(),
                    List.copyOf(first.getTrackIds()), first.getBlockingDisconnectorIds().size());
        });
        assertEquals(List.of("Yossi Cohen", 2, 1, List.of(2L), 1), crewAtFirst, "With its tracks and its blocking disconnectors of then");
        List<Number> vehicleRevisions = reading(reader -> reader.getRevisions(MaintenanceShiftVehicle.class, shiftVehicleId));
        assertEquals(2, vehicleRevisions.size());
        assertNull(reading(reader -> reader.find(MaintenanceShiftVehicle.class, shiftVehicleId, vehicleRevisions.getFirst()).getParkingTrackId()));
        MaintenanceShiftVehicle parked = reading(reader -> {
            MaintenanceShiftVehicle line = reader.find(MaintenanceShiftVehicle.class, shiftVehicleId, vehicleRevisions.getLast());
            line.getVehicle().getCode();
            return line;
        });
        assertEquals(31L, parked.getParkingTrackId());
        assertEquals("DR-" + vehicleId.toString().substring(0, 6), parked.getVehicle().getCode(), "The vehicle is read as it is now");
    }

    @Test
    void theInstrumentsOfAShiftAreInItsHistoryAndAreReadAsTheyAreNow() {
        // Llegan de mto-resources por SQL nativo, sin revision: la del turno los lee como estan ahora.
        UUID poleId = UUID.randomUUID();
        UUID detectorId = UUID.randomUUID();
        String suffix = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        inTransaction(em -> {
            instrumentRepository.upsertFromResources(poleId, "EP-" + suffix, "Earthing pole", "EARTHING_POLE", "SN-1", LocalDate.of(2027, 1, 10), true, 1L);
            instrumentRepository.upsertFromResources(detectorId, "VD-" + suffix, "Voltage detector", "VOLTAGE_DETECTOR", null, null, true, 2L);
            return null;
        });
        UUID shiftId = inTransaction(em -> {
            MaintenanceShift shift = MaintenanceShift.builder().code("SH-INS-" + suffix).shiftDate(LocalDate.of(2026, 10, 16))
                    .possessionType(PossessionType.FULL).trackIds(new java.util.LinkedHashSet<>(List.of(2L))).build();
            shift.getInstruments().add(em.find(MaintenanceInstrument.class, poleId));
            shift.getInstruments().add(em.find(MaintenanceInstrument.class, detectorId));
            em.persist(shift);
            return shift.getId();
        });
        inTransaction(em -> {
            em.find(MaintenanceShift.class, shiftId).getInstruments().removeIf(instrument -> instrument.getId().equals(detectorId));
            return null;
        });
        // La calibracion se renueva en mto-resources despues: la revision no la guarda, la lee.
        inTransaction(em -> instrumentRepository.upsertFromResources(poleId, "EP-" + suffix, "Earthing pole", "EARTHING_POLE", "SN-1",
                LocalDate.of(2028, 1, 10), true, 3L));

        List<Number> revisions = reading(reader -> reader.getRevisions(MaintenanceShift.class, shiftId));
        assertEquals(2, revisions.size(), "Taking an instrument out is a revision of the shift");
        List<String> atFirst = reading(reader -> reader.find(MaintenanceShift.class, shiftId, revisions.getFirst()).instrumentsByCode().stream()
                .map(MaintenanceInstrument::getCode).toList());
        assertEquals(List.of("EP-" + suffix, "VD-" + suffix), atFirst);
        List<LocalDate> atLast = reading(reader -> reader.find(MaintenanceShift.class, shiftId, revisions.getLast()).instrumentsByCode().stream()
                .map(MaintenanceInstrument::getCalibrationExpiresOn).toList());
        assertEquals(List.of(LocalDate.of(2028, 1, 10)), atLast, "The instrument is read as it is now");
    }

    private <T> T inTransaction(Function<EntityManager, T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.apply(entityManager));
    }

    private <T> T reading(Function<AuditReader, T> work) {
        return inTransaction(em -> work.apply(AuditReaderFactory.get(em)));
    }

    /**
     * El historial de una orden se lee como lo lee {@code GET /orders/{id}/revisions}: cada revision trae
     * sus tareas de entonces y, de cada una, sus tipos; el de una inspeccion, sus puntos. Envers busca esas
     * colecciones en las {@code _aud} por la columna del padre (los indices de V29), y las asociaciones
     * que no se auditan (el activo, los tipos de tarea) se cargan por lotes como estan ahora.
     */
    @Test
    void theHistoryOfAnOrderBringsItsTasksWithTheirTypesAndThatOfAnInspectionItsItemsAsTheyWereThen() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID[] ids = inTransaction(em -> {
            CatenaryAsset section = CatenaryAsset.builder().code("SEC-HIS-" + suffix).name("Section").type(CatenaryAssetType.TRACK_SECTION)
                    .trackId(2L).startKp(new BigDecimal("100.000")).endKp(new BigDecimal("900.000")).trackKind(TrackKind.MAIN).build();
            em.persist(section);
            MaintenanceOrder order = MaintenanceOrder.builder().code("MO-HIS-" + suffix).title("Preventive").type(MaintenanceOrderType.PREVENTIVE)
                    .priority(MaintenancePriority.LOW).asset(section).trackId(2L).build();
            em.persist(order);
            List<MaintenanceTaskType> types = em.createQuery("select t from MaintenanceTaskType t where t.code in ('RG-01', 'RG-08')",
                    MaintenanceTaskType.class).getResultList();
            for (int index = 1; index <= 3; index++) {
                CatenaryAsset profile = CatenaryAsset.builder().code("PRF-HIS-" + suffix + "-" + index).name("12-2.0" + index)
                        .type(CatenaryAssetType.PROFILE).trackId(2L).startKp(new BigDecimal(100 * index)).build();
                em.persist(profile);
                MaintenanceTask task = MaintenanceTask.builder().order(order).sequence(index).description("Profile " + index).asset(profile)
                        .taskTypes(new java.util.LinkedHashSet<>(types)).build();
                em.persist(task);
            }
            MaintenanceInspection inspection = MaintenanceInspection.builder().code("INS-HIS-" + suffix).asset(section)
                    .inspectionDate(LocalDate.of(2026, 3, 1)).result(InspectionResult.OK).build();
            InspectionTemplate template = em.createQuery("select t from InspectionTemplate t where t.active = true and t.assetType = :type",
                    InspectionTemplate.class).setParameter("type", CatenaryAssetType.PROFILE).getSingleResult();
            template.getItems().forEach(item -> inspection.getItems().add(MaintenanceInspectionItem.fromTemplate(inspection, item)));
            em.persist(inspection);
            return new UUID[] {order.getId(), inspection.getId()};
        });
        UUID orderId = ids[0];
        UUID inspectionId = ids[1];
        // Segunda revision de la orden: una tarea pierde un tipo, y la propia orden cambia de titulo.
        inTransaction(em -> {
            MaintenanceOrder order = em.find(MaintenanceOrder.class, orderId);
            order.setTitle("Preventive, second pass");
            MaintenanceTask first = order.getTasks().getFirst();
            first.getTaskTypes().removeIf(type -> "RG-08".equals(type.getCode()));
            return null;
        });
        int itemCount = inTransaction(em -> em.find(MaintenanceInspection.class, inspectionId).getItems().size());
        assertTrue(itemCount > 0, "The seeded checklist of a profile has items");

        List<List<Integer>> typesPerTaskByRevision = reading(reader -> {
            List<Object[]> rows = reader.createQuery().forRevisionsOfEntity(MaintenanceOrder.class, false, true)
                    .add(org.hibernate.envers.query.AuditEntity.id().eq(orderId))
                    .addOrder(org.hibernate.envers.query.AuditEntity.revisionNumber().asc()).getResultList();
            return rows.stream().map(row -> ((MaintenanceOrder) row[0]).getTasks().stream()
                    .sorted(java.util.Comparator.comparing(MaintenanceTask::getSequence))
                    .map(task -> {
                        assertTrue(task.getAsset().getCode().startsWith("PRF-HIS-" + suffix), "The asset is read as it is now");
                        return task.getTaskTypes().size();
                    }).toList()).toList();
        });
        assertEquals(List.of(List.of(2, 2, 2), List.of(1, 2, 2)), typesPerTaskByRevision,
                "Each revision of the order sees its tasks with the task types they had then");

        List<Integer> itemsByRevision = reading(reader -> {
            List<Object[]> rows = reader.createQuery().forRevisionsOfEntity(MaintenanceInspection.class, false, true)
                    .add(org.hibernate.envers.query.AuditEntity.id().eq(inspectionId)).getResultList();
            return rows.stream().map(row -> ((MaintenanceInspection) row[0]).getItems().size()).toList();
        });
        assertEquals(List.of(itemCount), itemsByRevision);
    }

    /**
     * Los seccionadores de bloqueo de un turno salen en cada revision del turno, hayan llegado solo por
     * datos maestros (SQL nativo, sin revision: lo normal) o se hayan editado por la API, y se leen como
     * estan ahora. El turno guarda sus ids, como sus vias: Envers no atiende a
     * {@code targetAuditMode = NOT_AUDITED} en un {@code @ManyToMany} cuyo destino es una entidad
     * auditada (unia la tabla de la relacion con {@code catenary_asset_aud}), y el seccionador sin
     * revision desaparecia del historial sin error.
     */
    @Test
    void theBlockingDisconnectorsOfAShiftAreInEveryRevisionWhetherTheyHaveRevisionsOfTheirOwnOrOnlyArrivedByMasterData() {
        String sourceId = "dsc-" + UUID.randomUUID();
        inTransaction(em -> assetRepository.upsertFromMasterData("mto-configuration", sourceId, "DSC-" + sourceId, "HSA-NS5", "DISCONNECTOR",
                6L, 2L, false, null, null, null, null, null, null, null, null, null, null, null, true, 10L));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID[] ids = inTransaction(em -> {
            CatenaryAsset fromMasterData = assetRepository.findBySourceServiceAndTypeAndSourceEntityId("mto-configuration",
                    CatenaryAssetType.DISCONNECTOR, sourceId).orElseThrow();
            CatenaryAsset withRevisions = CatenaryAsset.builder().code("DSC-API-" + suffix).name("HSA-NS6").type(CatenaryAssetType.DISCONNECTOR)
                    .trackId(2L).build();
            em.persist(withRevisions);
            MaintenanceShift shift = MaintenanceShift.builder().code("SH-DSC-" + suffix).shiftDate(LocalDate.of(2026, 10, 16))
                    .possessionType(PossessionType.FULL).trackIds(new java.util.LinkedHashSet<>(List.of(2L)))
                    .blockingDisconnectorIds(new java.util.LinkedHashSet<>(List.of(fromMasterData.getId(), withRevisions.getId()))).build();
            em.persist(shift);
            return new UUID[] {shift.getId(), fromMasterData.getId(), withRevisions.getId()};
        });
        UUID shiftId = ids[0];
        assertTrue(reading(reader -> reader.getRevisions(CatenaryAsset.class, ids[1])).isEmpty(), "Master data leaves no revision of the asset");
        assertEquals(1, reading(reader -> reader.getRevisions(CatenaryAsset.class, ids[2])).size());

        // Segunda revision: el turno cambia sin tocar sus seccionadores. Tercera: pierde el de la API.
        inTransaction(em -> {
            em.find(MaintenanceShift.class, shiftId).setObservations("Cut confirmed");
            return null;
        });
        inTransaction(em -> {
            MaintenanceShift shift = em.find(MaintenanceShift.class, shiftId);
            shift.getBlockingDisconnectorIds().remove(ids[2]);
            shift.setObservations("One disconnector closed again");
            return null;
        });
        // Y lo que se lee de cada uno es lo de ahora: el evento siguiente renombra el de datos maestros.
        inTransaction(em -> assetRepository.upsertFromMasterData("mto-configuration", sourceId, "DSC-" + sourceId, "HSA-NS5 renamed", "DISCONNECTOR",
                6L, 2L, false, null, null, null, null, null, null, null, null, null, null, null, true, 11L));

        // Como lo lee el historial del servicio: los ids de cada revision, y de cada id el activo de ahora.
        List<List<String>> namesByRevision = reading(reader -> {
            List<Object[]> rows = reader.createQuery().forRevisionsOfEntity(MaintenanceShift.class, false, true)
                    .add(org.hibernate.envers.query.AuditEntity.id().eq(shiftId))
                    .addOrder(org.hibernate.envers.query.AuditEntity.revisionNumber().asc()).getResultList();
            return rows.stream().map(row -> assetRepository.findAllById(((MaintenanceShift) row[0]).getBlockingDisconnectorIds()).stream()
                    .map(CatenaryAsset::getName).sorted().toList()).toList();
        });
        assertEquals(List.of(List.of("HSA-NS5 renamed", "HSA-NS6"), List.of("HSA-NS5 renamed", "HSA-NS6"), List.of("HSA-NS5 renamed")),
                namesByRevision);
        assertEquals(java.util.Set.of(ids[1]), inTransaction(em -> java.util.Set.copyOf(em.find(MaintenanceShift.class, shiftId).getBlockingDisconnectorIds())),
                "And the shift itself keeps only the one left");
        // Una revision no vuelve a escribir lo que no cambio: la fila del que sigue es la del alta.
        Number rowsOfTheOneThatStayed = inTransaction(em -> (Number) em.createNativeQuery(
                        "select count(*) from maintenance_shift_disconnector_aud where shift_id = :shift and disconnector_id = :disconnector")
                .setParameter("shift", shiftId).setParameter("disconnector", ids[1]).getSingleResult());
        assertEquals(1, rowsOfTheOneThatStayed.intValue());
    }

    @Test
    void removingAMaterialLineLeavesADeletedRevisionWithItsLastState() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID[] ids = inTransaction(em -> {
            CatenaryAsset asset = CatenaryAsset.builder().code("SEC-MAT-" + suffix).name("Section").type(CatenaryAssetType.TRACK_SECTION)
                    .trackId(2L).startKp(new BigDecimal("100.000")).endKp(new BigDecimal("200.000")).trackKind(TrackKind.MAIN).build();
            em.persist(asset);
            MaintenanceOrder order = MaintenanceOrder.builder().code("MO-MAT-" + suffix).title("Materials").type(MaintenanceOrderType.CORRECTIVE)
                    .priority(MaintenancePriority.LOW).asset(asset).build();
            em.persist(order);
            MaintenanceMaterialUsage line = MaintenanceMaterialUsage.builder().order(order).materialId(UUID.randomUUID()).materialCode("GA70")
                    .warehouseId(UUID.randomUUID()).plannedQuantity(new BigDecimal("2")).unit("ud").build();
            order.getMaterials().add(line);
            em.persist(line);
            return new UUID[] {order.getId(), line.getId()};
        });

        // Lo mismo que hace el servicio al quitar la linea.
        inTransaction(em -> {
            MaintenanceOrder order = em.find(MaintenanceOrder.class, ids[0]);
            MaintenanceMaterialUsage line = em.find(MaintenanceMaterialUsage.class, ids[1]);
            order.getMaterials().remove(line);
            em.remove(line);
            return null;
        });

        assertNull(inTransaction(em -> em.find(MaintenanceMaterialUsage.class, ids[1])));
        List<Object[]> rows = reading(reader -> {
            @SuppressWarnings("unchecked")
            List<Object[]> result = reader.createQuery().forRevisionsOfEntity(MaintenanceMaterialUsage.class, false, true)
                    .add(org.hibernate.envers.query.AuditEntity.id().eq(ids[1]))
                    .addOrder(org.hibernate.envers.query.AuditEntity.revisionNumber().asc()).getResultList();
            return result;
        });
        assertEquals(2, rows.size());
        assertEquals(RevisionType.ADD, rows.get(0)[2]);
        assertEquals(RevisionType.DEL, rows.get(1)[2]);
        MaintenanceMaterialUsage lastState = (MaintenanceMaterialUsage) rows.get(1)[0];
        assertEquals("GA70", lastState.getMaterialCode(), "store_data_at_delete keeps what the line was when it was removed");
        assertEquals(0, new BigDecimal("2").compareTo(lastState.getPlannedQuantity()));
    }

    @Test
    void theHistoryOfWhatHangsFromAMasterDataAssetReadsTheAssetAsItIsNow() {
        // Un activo que solo ha llegado por datos maestros no tiene revisiones (es SQL nativo), asi que
        // el historial de la orden, la tarea, la inspeccion o el defecto que cuelgan de el no puede ir a
        // buscarlo a catenary_asset_aud: ahi no esta, y leer su codigo era un 500.
        String sourceId = "prf-" + UUID.randomUUID();
        inTransaction(em -> assetRepository.upsertFromMasterData("mto-configuration", sourceId, "PRF-" + sourceId, "12-2.27", "PROFILE",
                6L, 2L, false, null, null, new BigDecimal("12847.990"), new BigDecimal("12847.990"), null, "A/S", null, null, null, null, null, true, 10L));
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID[] ids = inTransaction(em -> {
            CatenaryAsset asset = assetRepository.findBySourceServiceAndTypeAndSourceEntityId("mto-configuration", CatenaryAssetType.PROFILE, sourceId).orElseThrow();
            MaintenanceOrder order = MaintenanceOrder.builder().code("MO-MD-" + suffix).title("On a profile").type(MaintenanceOrderType.CORRECTIVE)
                    .priority(MaintenancePriority.LOW).asset(asset).build();
            em.persist(order);
            MaintenanceTask task = MaintenanceTask.builder().order(order).sequence(1).description("Dropper check").asset(asset).build();
            order.getTasks().add(task);
            em.persist(task);
            MaintenanceInspection inspection = MaintenanceInspection.builder().code("INS-MD-" + suffix).asset(asset)
                    .inspectionDate(LocalDate.of(2026, 9, 1)).result(InspectionResult.MINOR_DEFECT).build();
            em.persist(inspection);
            CatenaryDefect defect = CatenaryDefect.builder().code("DEF-MD-" + suffix).asset(asset).severity(DefectSeverity.LOW)
                    .description("Worn dropper").detectedAt(Instant.parse("2026-09-01T00:00:00Z")).build();
            em.persist(defect);
            return new UUID[] {order.getId(), task.getId(), inspection.getId(), defect.getId()};
        });
        assertTrue(reading(reader -> reader.getRevisions(CatenaryAsset.class, inTransaction(em ->
                assetRepository.findBySourceServiceAndTypeAndSourceEntityId("mto-configuration", CatenaryAssetType.PROFILE, sourceId).orElseThrow().getId()))).isEmpty());

        // Y el activo que se lee es el de ahora: el evento siguiente lo renombra.
        inTransaction(em -> assetRepository.upsertFromMasterData("mto-configuration", sourceId, "PRF-" + sourceId, "12-2.27 renamed", "PROFILE",
                6L, 2L, false, null, null, new BigDecimal("12847.990"), new BigDecimal("12847.990"), null, "A/S", null, null, null, null, null, true, 11L));

        assertEquals("12-2.27 renamed", assetNameInFirstRevision(MaintenanceOrder.class, ids[0], MaintenanceOrder::getAsset));
        assertEquals("12-2.27 renamed", assetNameInFirstRevision(MaintenanceTask.class, ids[1], MaintenanceTask::getAsset));
        assertEquals("12-2.27 renamed", assetNameInFirstRevision(MaintenanceInspection.class, ids[2], MaintenanceInspection::getAsset));
        assertEquals("12-2.27 renamed", assetNameInFirstRevision(CatenaryDefect.class, ids[3], CatenaryDefect::getAsset));
        String orderCode = reading(reader -> {
            MaintenanceOrder order = reader.find(MaintenanceOrder.class, ids[0], reader.getRevisions(MaintenanceOrder.class, ids[0]).getFirst());
            return order.getTasks().getFirst().getAsset().getCode();
        });
        assertEquals("PRF-" + sourceId, orderCode, "The tasks of an order revision read their asset the same way");
    }

    private <E> String assetNameInFirstRevision(Class<E> entityType, UUID id, Function<E, CatenaryAsset> asset) {
        return reading(reader -> {
            Number first = reader.getRevisions(entityType, id).getFirst();
            return asset.apply(reader.find(entityType, id, first)).getName();
        });
    }

    @Test
    void masterDataUpsertsLeaveNoRevisionWhileAnApiEditOfTheSameAssetDoes() {
        String sourceId = "prf-" + UUID.randomUUID();
        inTransaction(em -> assetRepository.upsertFromMasterData("mto-configuration", sourceId, "PRF-" + sourceId, "12-2.27", "PROFILE",
                6L, 2L, false, null, null, new BigDecimal("12847.990"), new BigDecimal("12847.990"), null, "A/S", null, null, null, null, null, true, 10L));
        UUID assetId = inTransaction(em -> assetRepository.findBySourceServiceAndTypeAndSourceEntityId("mto-configuration", CatenaryAssetType.PROFILE, sourceId).orElseThrow().getId());

        assertTrue(reading(reader -> reader.getRevisions(CatenaryAsset.class, assetId)).isEmpty(), "Native SQL bypasses Envers on purpose");

        inTransaction(em -> assetRepository.upsertFromMasterData("mto-configuration", sourceId, "PRF-" + sourceId, "12-2.27 renamed", "PROFILE",
                6L, 2L, false, null, null, new BigDecimal("12847.990"), new BigDecimal("12847.990"), null, "A/S", null, null, null, null, null, true, 11L));
        assertTrue(reading(reader -> reader.getRevisions(CatenaryAsset.class, assetId)).isEmpty());

        inTransaction(em -> {
            CatenaryAsset asset = em.find(CatenaryAsset.class, assetId);
            asset.setDescription("Edited through the API");
            asset.setPreventiveIntervalDays(180);
            return null;
        });

        List<Number> revisions = reading(reader -> reader.getRevisions(CatenaryAsset.class, assetId));
        assertEquals(1, revisions.size());
        CatenaryAsset audited = reading(reader -> reader.find(CatenaryAsset.class, assetId, revisions.getFirst()));
        assertEquals("Edited through the API", audited.getDescription());
        assertEquals("12-2.27 renamed", audited.getName(), "The revision snapshots the row as the event left it");
        List<Object[]> rows = reading(reader -> {
            @SuppressWarnings("unchecked")
            List<Object[]> result = reader.createQuery().forRevisionsOfEntity(CatenaryAsset.class, false, true)
                    .add(org.hibernate.envers.query.AuditEntity.id().eq(assetId)).getResultList();
            return result;
        });
        assertEquals(RevisionType.MOD, rows.getFirst()[2], "Without an ADD revision the first API edit is recorded as a modification");
        assertEquals("system", ((AuditRevision) rows.getFirst()[1]).getUsername(), "No authenticated user: the system is the author");

        // Desactivarlo aqui es una escritura de la API: deja revision, y el siguiente evento no la deshace.
        inTransaction(em -> {
            em.find(CatenaryAsset.class, assetId).disableLocally();
            return null;
        });
        inTransaction(em -> assetRepository.upsertFromMasterData("mto-configuration", sourceId, "PRF-" + sourceId, "12-2.27 renamed", "PROFILE",
                6L, 2L, false, null, null, new BigDecimal("12847.990"), new BigDecimal("12847.990"), null, "A/S", null, null, null, null, null, true, 12L));
        List<Number> afterDisable = reading(reader -> reader.getRevisions(CatenaryAsset.class, assetId));
        assertEquals(2, afterDisable.size());
        CatenaryAsset disabled = reading(reader -> reader.find(CatenaryAsset.class, assetId, afterDisable.getLast()));
        assertTrue(disabled.getDisabledLocally());
        assertFalse(disabled.getEnabled());
        Boolean enabledNow = inTransaction(em -> em.find(CatenaryAsset.class, assetId).getEnabled());
        assertFalse(enabledNow, "The event after it does not undo the local decision");
    }
}
