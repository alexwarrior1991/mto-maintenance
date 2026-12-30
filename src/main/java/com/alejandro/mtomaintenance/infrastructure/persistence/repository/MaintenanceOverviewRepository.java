package com.alejandro.mtomaintenance.infrastructure.persistence.repository;

import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrderStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.SectionInsulatorInstallation;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Las lecturas del panel y del mapa de mantenimiento ({@code GET /reports/dashboard} y {@code /reports/map}).
 *
 * <p>Todas hablan del mismo {@link OverviewScope} y devuelven proyecciones con lo justo: sin filtros son todos los
 * activos de la red, y cargarlos como entidades traeria treinta columnas de cada uno. Los estados van como parametro
 * y no como literal JPQL, por lo mismo que en {@link MaintenanceReportRepository}.</p>
 */
@Repository
public class MaintenanceOverviewRepository {

    /** Una orden que ya es trabajo: un borrador todavia no lo es. */
    private static final List<MaintenanceOrderStatus> UNDERWAY =
            List.of(MaintenanceOrderStatus.PLANNED, MaintenanceOrderStatus.ASSIGNED, MaintenanceOrderStatus.IN_PROGRESS);

    private static final List<MaintenanceTaskStatus> OPEN_TASK = List.of(MaintenanceTaskStatus.PENDING, MaintenanceTaskStatus.IN_PROGRESS);

    /** Lo que se revisa: activo y todo menos los tramos, que son un sitio y no una cosa. */
    private static final String CHECKABLE = """
              and asset.enabled = true
              and asset.type <> :section
            """;

    @PersistenceContext
    private EntityManager entityManager;

    /** Lo que se lee de un activo. */
    public record OverviewAsset(
            UUID id,
            String name,
            CatenaryAssetType type,
            Long executionPackageId,
            Long trackId,
            Long connectedTrackId,
            Long stationId,
            BigDecimal startKp,
            BigDecimal endKp,
            Integer cantileverCount,
            String sectioning,
            SectionInsulatorInstallation installationType,
            String sourceEntityId,
            String profileSourceId,
            Integer preventiveIntervalDays,
            Instant lastPreventiveCompletedAt
    ) {
    }

    /** Una aguja de un aislador, para saber donde esta en cada una de sus dos vias. */
    public record OverviewTurnout(UUID assetId, Long trackId, BigDecimal kp) {
    }

    /** Lo que se lee de un defecto. Donde esta lo dice su activo, como para el avance. */
    public record OverviewDefect(
            UUID id,
            String code,
            DefectSeverity severity,
            DefectStatus status,
            String description,
            Instant detectedAt,
            Instant resolvedAt,
            BigDecimal kp,
            LocalDate repairPlannedDate,
            UUID assetId,
            String assetName,
            CatenaryAssetType assetType,
            Long executionPackageId,
            Long trackId,
            Long connectedTrackId,
            Long stationId,
            UUID orderId,
            String orderCode
    ) {
    }

    public record LastCompletedTask(UUID assetId, Instant completedAt) {
    }

    public record LastInspection(UUID assetId, LocalDate inspectedOn) {
    }

    /** Los activos en el orden fisico de su via: por su puesto y, sin el, por su kp. */
    public List<OverviewAsset> findAssets(OverviewScope scope) {
        return checkable(scope, OverviewAsset.class, """
                select new com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository$OverviewAsset(
                    asset.id, asset.name, asset.type, asset.executionPackageId, asset.trackId, asset.connectedTrackId, asset.stationId,
                    asset.startKp, asset.endKp, asset.cantileverCount, asset.sectioning, asset.installationType, asset.sourceEntityId,
                    asset.profileSourceId, asset.preventiveIntervalDays, asset.lastPreventiveCompletedAt)
                from CatenaryAsset asset
                """, """
                order by asset.trackId nulls last, asset.orderInTrack nulls last, asset.startKp nulls last, asset.code
                """).getResultList();
    }

    /** Las agujas de los aisladores, de menor a mayor kp. */
    public List<OverviewTurnout> findTurnouts(OverviewScope scope) {
        return checkable(scope, OverviewTurnout.class, """
                select new com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository$OverviewTurnout(
                    asset.id, turnout.trackId, turnout.kp)
                from CatenaryAssetSwitch turnout join turnout.asset asset
                """, """
                  and turnout.kp is not null and turnout.trackId is not null
                order by turnout.kp, turnout.code
                """).getResultList();
    }

    /** La ultima tarea completada de cada activo antes de un instante. */
    public List<LastCompletedTask> findLastCompletedTasks(OverviewScope scope, Instant before) {
        return checkable(scope, LastCompletedTask.class, """
                select new com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository$LastCompletedTask(
                    asset.id, max(task.completedAt))
                from MaintenanceTask task join task.asset asset
                """, """
                  and task.status = :completed and task.completedAt < :before
                group by asset.id
                """)
                .setParameter("completed", MaintenanceTaskStatus.COMPLETED)
                .setParameter("before", before)
                .getResultList();
    }

    /** La ultima inspeccion de cada activo hasta un dia, incluido. */
    public List<LastInspection> findLastInspections(OverviewScope scope, LocalDate until) {
        return checkable(scope, LastInspection.class, """
                select new com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository$LastInspection(
                    asset.id, max(inspection.inspectionDate))
                from MaintenanceInspection inspection join inspection.asset asset
                """, """
                  and inspection.inspectionDate <= :until
                group by asset.id
                """)
                .setParameter("until", until)
                .getResultList();
    }

    /** Los activos con una tarea abierta en una orden planificada, asignada o en marcha. */
    public Set<UUID> findAssetIdsWithOpenTask(OverviewScope scope) {
        return new HashSet<>(checkable(scope, UUID.class, """
                select distinct asset.id
                from MaintenanceTask task join task.asset asset join task.order o
                """, """
                  and task.status in :openTask and o.status in :underway
                """)
                .setParameter("openTask", OPEN_TASK)
                .setParameter("underway", UNDERWAY)
                .getResultList());
    }

    /**
     * Los defectos que estuvieron abiertos en algun momento entre dos instantes. Los descartados no, porque no eran
     * defectos. Entran los de un tramo y los de un activo desactivado: siguen sin arreglar.
     *
     * @param from  lo resuelto antes ya no cuenta
     * @param until lo detectado desde entonces, tampoco
     */
    public List<OverviewDefect> findDefects(OverviewScope scope, Instant from, Instant until) {
        return scope.bind(entityManager.createQuery("""
                select new com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository$OverviewDefect(
                    defect.id, defect.code, defect.severity, defect.status, defect.description, defect.detectedAt, defect.resolvedAt,
                    defect.startKp, defect.repairPlannedDate, asset.id, asset.name, asset.type, asset.executionPackageId, asset.trackId,
                    asset.connectedTrackId, asset.stationId, o.id, o.code)
                from CatenaryDefect defect join defect.asset asset left join defect.order o
                """ + scope.condition() + """
                  and defect.status <> :discarded
                  and defect.detectedAt < :until
                  and (defect.resolvedAt is null or defect.resolvedAt >= :from)
                order by defect.detectedAt, defect.code
                """, OverviewDefect.class))
                .setParameter("discarded", DefectStatus.DISCARDED)
                .setParameter("from", from)
                .setParameter("until", until)
                .getResultList();
    }

    /** Una consulta sobre lo que se revisa de un ambito: lo que se elige, y lo que va detras del {@code where} comun. */
    private <T> TypedQuery<T> checkable(OverviewScope scope, Class<T> type, String select, String rest) {
        return scope.bind(entityManager.createQuery(select + scope.condition() + CHECKABLE + rest, type))
                .setParameter("section", CatenaryAssetType.TRACK_SECTION);
    }
}
