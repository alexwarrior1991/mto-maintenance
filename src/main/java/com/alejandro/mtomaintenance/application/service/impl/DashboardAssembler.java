package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByTrack;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressByType;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressGroup;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.CheckedAsset;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.FoundDefect;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.Names;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

/**
 * Monta el panel: agrupa lo leido por paquete, via y tipo, y se lo da a {@link ProgressStatistics} y a
 * {@link DefectStatistics}, que son quienes cuentan.
 */
final class DashboardAssembler {

    /** En el orden en que se enseñan: lo que se recorre primero y lo que cuelga de ello despues. */
    private static final List<CatenaryAssetType> TYPES =
            List.of(CatenaryAssetType.PROFILE, CatenaryAssetType.DISCONNECTOR, CatenaryAssetType.SECTION_INSULATOR);

    private final MaintenanceOverview overview;
    private final Names names;
    private final Long executionPackageId;
    private final Long trackId;
    private final List<CheckedAsset> assets;
    private final List<FoundDefect> defects;

    DashboardAssembler(MaintenanceOverview overview, Long executionPackageId, Long trackId) {
        this.overview = overview;
        this.names = overview.names();
        this.executionPackageId = executionPackageId;
        this.trackId = trackId;
        this.assets = overview.assets().stream()
                .filter(checked -> isOfTheTrack(checked.asset().trackId(), checked.asset().connectedTrackId())).toList();
        this.defects = overview.defects().stream()
                .filter(found -> isOfTheTrack(found.defect().trackId(), found.defect().connectedTrackId())).toList();
    }

    MaintenanceDashboardResponse assemble(Instant generatedAt) {
        DefectStatistics statistics = new DefectStatistics(defects);
        return new MaintenanceDashboardResponse(generatedAt, overview.period().from(), overview.period().to(),
                executionPackageId, names.ofPackage(executionPackageId), trackId, names.ofTrack(trackId),
                ProgressStatistics.of(assets), progressBy(DashboardAssembler::packageKey), progressBy(this::trackKey), progressByType(),
                statistics.figures(), statistics.bySeverity(), statistics.byMonth(overview.period(), overview.today()),
                statistics.openByAge(), openDefectsByTrack());
    }

    /**
     * Con una via elegida cuenta lo suyo y lo que la une con otra, como en el informe de avance. El seccionador que solo
     * cuelga de uno de sus postes y maniobra otra es de la otra, aunque el mapa lo dibuje en su poste.
     */
    private boolean isOfTheTrack(Long own, Long connected) {
        return trackId == null || trackId.equals(own) || trackId.equals(connected);
    }

    /** Con una via elegida todo va en ella, tambien lo que llega por su otra via. */
    private TrackKey trackKey(Long packageId, Long ownTrackId) {
        return new TrackKey(packageId, trackId == null ? ownTrackId : trackId);
    }

    private static TrackKey packageKey(Long packageId, Long ownTrackId) {
        return new TrackKey(packageId, null);
    }

    /** El avance y los defectos abiertos de cada grupo, por paquete o por via segun la clave. */
    private List<ProgressGroup> progressBy(BiFunction<Long, Long, TrackKey> key) {
        Map<TrackKey, Long> open = defects.stream()
                .filter(FoundDefect::open)
                .collect(Collectors.groupingBy(found -> key.apply(found.defect().executionPackageId(), found.defect().trackId()),
                        Collectors.counting()));
        return assets.stream()
                .collect(Collectors.groupingBy(checked -> key.apply(checked.asset().executionPackageId(), checked.asset().trackId())))
                .entrySet().stream()
                .sorted(Map.Entry.comparingByKey(TrackKey.byName(names)))
                .map(entry -> new ProgressGroup(entry.getKey().executionPackageId(), names.ofPackage(entry.getKey().executionPackageId()),
                        entry.getKey().trackId(), names.ofTrack(entry.getKey().trackId()), ProgressStatistics.of(entry.getValue()),
                        open.getOrDefault(entry.getKey(), 0L)))
                .toList();
    }

    private List<ProgressByType> progressByType() {
        Map<CatenaryAssetType, List<CheckedAsset>> byType = assets.stream().collect(Collectors.groupingBy(checked -> checked.asset().type()));
        return TYPES.stream()
                .filter(byType::containsKey)
                .map(type -> new ProgressByType(type, ProgressStatistics.of(byType.get(type))))
                .toList();
    }

    private List<DefectsByTrack> openDefectsByTrack() {
        return defects.stream()
                .filter(FoundDefect::open)
                .collect(Collectors.groupingBy(found -> trackKey(found.defect().executionPackageId(), found.defect().trackId())))
                .entrySet().stream()
                .sorted(Map.Entry.comparingByKey(TrackKey.byName(names)))
                .map(entry -> openDefectsOf(entry.getKey(), entry.getValue()))
                // El orden por nombre se conserva entre las que empatan.
                .sorted(Comparator.comparingLong(DefectsByTrack::open).thenComparingLong(DefectsByTrack::critical)
                        .thenComparingLong(DefectsByTrack::high).reversed())
                .toList();
    }

    private DefectsByTrack openDefectsOf(TrackKey key, List<FoundDefect> open) {
        DefectStatistics own = new DefectStatistics(open);
        return new DefectsByTrack(key.executionPackageId(), names.ofPackage(key.executionPackageId()), key.trackId(), names.ofTrack(key.trackId()),
                open.size(), own.openOf(DefectSeverity.LOW), own.openOf(DefectSeverity.MEDIUM), own.openOf(DefectSeverity.HIGH),
                own.openOf(DefectSeverity.CRITICAL));
    }
}
