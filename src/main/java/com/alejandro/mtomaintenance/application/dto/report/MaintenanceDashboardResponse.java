package com.alejandro.mtomaintenance.application.dto.report;

import com.alejandro.mtomaintenance.domain.model.DefectAge;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * El panel de mantenimiento: como va la revision de la catenaria en un periodo y que pasa con sus defectos, de
 * todo, de un paquete o de una via. Las cifras ya vienen contadas: quien lo pinta solo dibuja.
 *
 * <p>Ejemplo, recortado:</p>
 * <pre>{@code
 * {"from": "2026-01-01", "to": "2026-12-29", "executionPackageId": 8, "executionPackageName": "EP6",
 *  "progress": {"total": 873, "checked": 612, "inProgress": 48, "pending": 213, "ratio": 0.7010, "coveredKm": 31.4, "totalKm": 44.9},
 *  "defects": {"openAtStart": 12, "detected": 48, "resolved": 37, "open": 23, "beingRepaired": 6, "resolvedRatio": 0.6167, ...}}
 * }</pre>
 *
 * @param byPackage  el avance de cada paquete; solo trae varios sin paquete ni via elegidos
 * @param byTrack    el avance de cada via, en el orden de su paquete y su nombre
 * @param openTracks las vias con defectos abiertos, la que mas tiene primero
 */
public record MaintenanceDashboardResponse(
        Instant generatedAt,
        LocalDate from,
        LocalDate to,
        Long executionPackageId,
        String executionPackageName,
        Long trackId,
        String trackName,
        ProgressFigures progress,
        List<ProgressGroup> byPackage,
        List<ProgressGroup> byTrack,
        List<ProgressByType> byType,
        DefectFigures defects,
        List<DefectsBySeverity> bySeverity,
        List<DefectsByMonth> byMonth,
        List<DefectsByAge> byAge,
        List<DefectsByTrack> openTracks
) {

    /**
     * Como va la revision. {@code checked + inProgress + pending = total}. Los km son de los vanos: cada perfil
     * cuenta el suyo, hasta el siguiente de su via.
     */
    public record ProgressFigures(long total, long checked, long inProgress, long pending, BigDecimal ratio, BigDecimal coveredKm,
                                  BigDecimal totalKm) {
    }

    /** El avance de un paquete ({@code trackId} nulo) o de una via. Sin nombre guardado, quien lo pinta usa el id. */
    public record ProgressGroup(Long executionPackageId, String executionPackageName, Long trackId, String trackName,
                                ProgressFigures progress, long openDefects) {
    }

    public record ProgressByType(CatenaryAssetType assetType, ProgressFigures progress) {
    }

    /**
     * Los defectos del periodo. Lo que habia abierto al empezar y lo detectado es lo mismo que lo resuelto y lo que
     * queda abierto: {@code openAtStart + detected = resolved + open}. Los descartados no cuentan.
     *
     * @param beingRepaired de los abiertos, los que tienen una orden en marcha (estado {@code IN_PROGRESS})
     * @param resolvedRatio lo resuelto sobre todo lo que hubo; nulo si no hubo nada
     * @param averageResolutionDays los dias de detectarlo a resolverlo, de los resueltos en el periodo; nulo sin ninguno
     */
    public record DefectFigures(long openAtStart, long detected, long resolved, long open, long beingRepaired, BigDecimal resolvedRatio,
                                BigDecimal averageResolutionDays, BigDecimal averageCriticalResolutionDays, OldestDefect oldestCritical) {
    }

    /** El critico que mas tiempo lleva abierto. */
    public record OldestDefect(UUID id, String code, long days) {
    }

    public record DefectsBySeverity(DefectSeverity severity, long detected, long resolved, long open, long beingRepaired) {
    }

    /** @param open los que quedaban abiertos al acabar el mes */
    public record DefectsByMonth(YearMonth month, long detected, long resolved, long open) {
    }

    /** Los abiertos, segun el tiempo que llevan. */
    public record DefectsByAge(DefectAge age, long open) {
    }

    public record DefectsByTrack(Long executionPackageId, String executionPackageName, Long trackId, String trackName, long open,
                                 long low, long medium, long high, long critical) {
    }
}
