package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.export.ReportDocument;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.Appendix;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.Column;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.FigureRow;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.Table;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Tile;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Tiles;
import com.alejandro.mtomaintenance.application.dto.export.ReportValue;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter.DefectSituation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapDefect;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapEquipment;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapPole;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapStation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapTrack;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * El mapa impreso: cada via dibujada por filas de postes, con lo que casa con los filtros encendido y lo demas apagado, y
 * detras sus defectos. El .xlsx lleva ademas todos los activos que casan.
 */
final class MapReportLayout {

    private static final String REPORT = "maintenance-map";
    private static final String SHEET = "Summary";

    private static final List<Column> ASSET_COLUMNS = List.of(
            new Column("Package", 7), new Column("Track", 8), new Column("Asset", 8), new Column("Asset type", 9), new Column("KP", 7),
            new Column("Cantilevers", 5), new Column("State", 6), new Column("Last checked", 7), new Column("Next due", 7),
            new Column("Open defects", 5), new Column("Resolved defects", 5));

    private MapReportLayout() {
    }

    static ReportDocument of(MaintenanceMapResponse map, MaintenanceMapFilter filter, ReportTime time) {
        List<String> packages = map.tracks().stream()
                .map(track -> ReportLabels.executionPackage(track.executionPackageId(), track.executionPackageName())).distinct().toList();
        String scope = filter.executionPackageId() == null && filter.trackIds().isEmpty() ? null : only(packages);
        String track = filter.trackIds().isEmpty() ? null
                : only(map.tracks().stream().map(one -> ReportLabels.track(one.trackId(), one.trackName())).toList());
        return new ReportDocument(
                ReportLayouts.fileBaseName(REPORT, ReportLayouts.text(map.from()), ReportLayouts.text(map.to()), scope, track),
                SHEET, "Maintenance map",
                ReportLayouts.subtitle(scope == null ? "All packages" : scope, track, ReportLayouts.period(map.from(), map.to()), filters(map, filter)),
                ReportDocument.Layout.LANDSCAPE, time.generated(), List.of(), null, List.of(),
                List.of(new Appendix("Defects", TrackFigures.defectTable(map.tracks(), time)), new Appendix("Assets", assetTable(map.tracks()), false)),
                figures(map));
    }

    /** El nombre si es uno solo; con varios no cabe en un titulo ni en un fichero. */
    private static String only(List<String> names) {
        return names.size() == 1 ? names.getFirst() : null;
    }

    private static List<FigureRow> figures(MaintenanceMapResponse map) {
        MapFigures matching = map.matching();
        List<FigureRow> rows = new ArrayList<>(List.of(FigureRow.of(new Tiles("Summary", List.of(
                new Tile("Assets", String.valueOf(matching.assets()), "of " + map.total().assets() + " on the map"),
                new Tile("Checked", String.valueOf(matching.checked()), ReportLayouts.percent(Ratios.of(matching.checked(), matching.assets()))),
                new Tile("In progress", String.valueOf(matching.inProgress()), ReportLayouts.percent(Ratios.of(matching.inProgress(), matching.assets()))),
                new Tile("Pending", String.valueOf(matching.pending()), ReportLayouts.percent(Ratios.of(matching.pending(), matching.assets()))),
                new Tile("Open defects", String.valueOf(matching.openDefects()), "of " + map.total().openDefects()),
                new Tile("Resolved defects", String.valueOf(matching.resolvedDefects()), "of " + map.total().resolvedDefects()))))));
        map.tracks().stream().map(TrackFigures::cropped).filter(track -> !track.poles().isEmpty())
                .forEach(track -> rows.add(FigureRow.of(TrackFigures.diagram(track))));
        return rows;
    }

    // ------------------------------------------------------------------------------------ filtros

    private static String filters(MaintenanceMapResponse map, MaintenanceMapFilter filter) {
        return ReportLayouts.subtitle(
                stationOf(map, filter.stationId()),
                list(filter.assetTypes(), ReportLabels::of),
                list(filter.states(), ReportLabels::of),
                filter.severities().isEmpty() ? null : "severity " + list(filter.severities(), ReportLabels::of),
                situation(filter.defects()),
                range(filter.fromKp(), filter.toKp()));
    }

    private static String stationOf(MaintenanceMapResponse map, Long stationId) {
        return stationId == null ? null : map.tracks().stream().flatMap(track -> track.stations().stream())
                .filter(station -> station.stationId().equals(stationId)).findFirst()
                .map(MapReportLayout::nameOf).orElse("Station #" + stationId);
    }

    private static String nameOf(MapStation station) {
        return ReportLabels.station(station.stationId(), station.name(), station.fullName());
    }

    /** En el orden de su enumerado, para que el mismo filtro se lea siempre igual. */
    private static <E extends Enum<E>> String list(Collection<E> values, Function<E, String> label) {
        return values.isEmpty() ? null : values.stream().sorted().map(label).collect(Collectors.joining(", "));
    }

    private static String situation(DefectSituation situation) {
        return switch (situation) {
            case null -> null;
            case ANY -> "with defects";
            case OPEN -> "with open defects";
            case RESOLVED -> "with resolved defects";
        };
    }

    private static String range(BigDecimal from, BigDecimal to) {
        if (from == null && to == null) {
            return null;
        }
        return "KP " + (from == null ? "" : "from " + ReportLayouts.kp(from)) + (from == null || to == null ? "" : " ")
                + (to == null ? "" : "to " + ReportLayouts.kp(to));
    }

    // ------------------------------------------------------------------------------------ activos

    private static Table assetTable(List<MapTrack> tracks) {
        return new Table(ASSET_COLUMNS, tracks.stream().flatMap(track -> Stream.concat(
                track.poles().stream().filter(MapPole::matches).map(pole -> row(track, pole)),
                // Lo que une dos vias sale en las dos: en la tabla, solo en la suya.
                track.equipment().stream().filter(item -> item.matches() && !item.connects()).map(item -> row(track, item)))).toList());
    }

    private static List<ReportValue> row(MapTrack track, MapPole pole) {
        return row(track, pole.name(), CatenaryAssetType.PROFILE, pole.kp(), pole.cantilevers(), pole.state(), pole.lastCheckedOn(), pole.dueOn(),
                defectsOf(track, pole.id()));
    }

    private static List<ReportValue> row(MapTrack track, MapEquipment item) {
        return row(track, item.name(), item.type(), item.kp(), null, item.state(), item.lastCheckedOn(), item.dueOn(), defectsOf(track, item.id()));
    }

    private static List<MapDefect> defectsOf(MapTrack track, UUID assetId) {
        return track.defects().stream().filter(defect -> defect.assetId().equals(assetId)).toList();
    }

    private static List<ReportValue> row(MapTrack track, String name, CatenaryAssetType type, BigDecimal kp, Integer cantilevers, AssetCheckState state,
                                         LocalDate lastCheckedOn, LocalDate dueOn, List<MapDefect> defects) {
        long open = defects.stream().filter(MapDefect::open).count();
        return List.of(
                ReportValue.text(ReportLabels.executionPackage(track.executionPackageId(), track.executionPackageName())),
                ReportValue.text(ReportLabels.track(track.trackId(), track.trackName())),
                ReportValue.text(name), ReportValue.text(ReportLabels.singular(type)), ReportValue.text(ReportLayouts.kp(kp)),
                ReportValue.count(cantilevers), ReportValue.text(ReportLabels.of(state)), ReportValue.date(lastCheckedOn), ReportValue.date(dueOn),
                ReportValue.count(open), ReportValue.count(defects.size() - open));
    }
}
