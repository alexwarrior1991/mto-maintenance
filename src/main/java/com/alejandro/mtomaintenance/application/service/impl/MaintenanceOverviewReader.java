package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.CheckedAsset;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.FoundDefect;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.Names;
import com.alejandro.mtomaintenance.configuration.reports.ReportProperties;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.domain.model.ReportPeriod;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository.Kind;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewDefect;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.OverviewScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Lee un ambito y decide como esta cada cosa. Las reglas del panel y del mapa viven solo aqui:
 *
 * <ul>
 *   <li>Un activo esta <b>revisado</b> si en el periodo tuvo una tarea completada o una inspeccion, como en el informe
 *       de avance; <b>en curso</b>, si no, y hoy tiene una tarea abierta en una orden planificada o en marcha; y si no,
 *       <b>pendiente</b>. Un periodo que ya paso no tiene nada en curso: el trabajo abierto es de hoy.</li>
 *   <li>Un defecto <b>abierto</b> es el que lo estaba al acabar el periodo, y uno <b>resuelto</b>, el que se resolvio
 *       dentro de el.</li>
 * </ul>
 *
 * <p>Los dias son los de la zona de los informes, la misma en la que se imprimen.</p>
 */
@Component
@RequiredArgsConstructor
class MaintenanceOverviewReader {

    private final MaintenanceOverviewRepository repository;
    private final InfrastructureNameRepository names;
    private final ReportProperties properties;

    /** @param from y {@code to}, los dos incluidos; sin fin, hoy, y sin principio, desde el 1 de enero */
    MaintenanceOverview read(OverviewScope scope, LocalDate from, LocalDate to) {
        ZoneId zone = properties.zone();
        LocalDate today = LocalDate.now(zone);
        ReportPeriod period = DomainGuard.domain(() -> ReportPeriod.of(from, to, today));
        return new MaintenanceOverview(period, today, zone, assets(scope, period, today, zone), defects(scope, period, today, zone),
                new Names(names.findAll(Kind.EXECUTION_PACKAGE), names.findAll(Kind.TRACK), names.findAll(Kind.STATION)));
    }

    private List<CheckedAsset> assets(OverviewScope scope, ReportPeriod period, LocalDate today, ZoneId zone) {
        Map<UUID, LocalDate> lastWork = lastWork(scope, period, zone);
        Set<UUID> underway = period.contains(today) ? repository.findAssetIdsWithOpenTask(scope) : Set.of();
        return repository.findAssets(scope).stream()
                .map(asset -> judge(asset, lastWork.get(asset.id()), underway.contains(asset.id()), period, zone))
                .toList();
    }

    /** El ultimo dia que se trabajo en cada activo, de una tarea o de una inspeccion, hasta el final del periodo. */
    private Map<UUID, LocalDate> lastWork(OverviewScope scope, ReportPeriod period, ZoneId zone) {
        Map<UUID, LocalDate> days = new HashMap<>();
        repository.findLastInspections(scope, period.to())
                .forEach(inspection -> days.put(inspection.assetId(), inspection.inspectedOn()));
        repository.findLastCompletedTasks(scope, period.end(zone))
                .forEach(task -> days.merge(task.assetId(), LocalDate.ofInstant(task.completedAt(), zone), MaintenanceOverviewReader::later));
        return days;
    }

    private static CheckedAsset judge(OverviewAsset asset, LocalDate lastWork, boolean underway, ReportPeriod period, ZoneId zone) {
        // Lo que el activo guarda de su ultimo preventivo cuenta igual que en el informe de avance.
        LocalDate preventive = dayOf(asset.lastPreventiveCompletedAt(), zone);
        LocalDate lastChecked = preventive == null || preventive.isAfter(period.to()) ? lastWork : later(preventive, lastWork);
        if (period.contains(lastChecked)) {
            return new CheckedAsset(asset, AssetCheckState.CHECKED, lastChecked);
        }
        return new CheckedAsset(asset, underway ? AssetCheckState.IN_PROGRESS : AssetCheckState.PENDING, lastChecked);
    }

    private List<FoundDefect> defects(OverviewScope scope, ReportPeriod period, LocalDate today, ZoneId zone) {
        return repository.findDefects(scope, period.start(zone), period.end(zone)).stream()
                .map(defect -> judge(defect, period, today, zone))
                .toList();
    }

    private static FoundDefect judge(OverviewDefect defect, ReportPeriod period, LocalDate today, ZoneId zone) {
        boolean open = defect.resolvedAt() == null || !defect.resolvedAt().isBefore(period.end(zone));
        LocalDate detectedOn = dayOf(defect.detectedAt(), zone);
        LocalDate resolvedOn = dayOf(defect.resolvedAt(), zone);
        LocalDate lastDay = period.to().isAfter(today) ? today : period.to();
        long days = ChronoUnit.DAYS.between(detectedOn, open ? lastDay : resolvedOn);
        return new FoundDefect(defect, open, !defect.detectedAt().isBefore(period.start(zone)), detectedOn, resolvedOn, Math.max(0, days));
    }

    private static LocalDate dayOf(Instant instant, ZoneId zone) {
        return instant == null ? null : LocalDate.ofInstant(instant, zone);
    }

    private static LocalDate later(LocalDate one, LocalDate other) {
        return other == null || one.isAfter(other) ? one : other;
    }
}
