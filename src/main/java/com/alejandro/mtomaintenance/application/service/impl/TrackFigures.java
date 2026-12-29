package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.export.ReportDocument;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Equipment;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.EquipmentKind;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Pin;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Pole;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Ribbon;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.TrackDiagram;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Zone;
import com.alejandro.mtomaintenance.application.dto.export.ReportValue;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapDefect;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapEquipment;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapPole;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapTrack;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Las vias del mapa como figuras de un informe, y la tabla de sus defectos. Lo comparten el panel y el mapa impresos. */
final class TrackFigures {

    private static final int DEFAULT_CANTILEVERS = 1;
    /** Los postes que se dejan a cada lado de lo que casa, para reconocer el sitio. */
    private static final int CONTEXT_POLES = 4;

    private static final List<ReportDocument.Column> DEFECT_COLUMNS = List.of(
            new ReportDocument.Column("Defect", 7),
            new ReportDocument.Column("Severity", 5),
            new ReportDocument.Column("Situation", 6),
            new ReportDocument.Column("Package", 7),
            new ReportDocument.Column("Track", 8),
            new ReportDocument.Column("Asset", 8),
            new ReportDocument.Column("Asset type", 9),
            new ReportDocument.Column("KP", 7),
            new ReportDocument.Column("Detected", 7),
            new ReportDocument.Column("Resolved", 7),
            new ReportDocument.Column("Days", 4),
            new ReportDocument.Column("Order", 7),
            new ReportDocument.Column("Description", 22));

    private TrackFigures() {
    }

    // --------------------------------------------------------------------------------------- vias

    static String nameOf(MapTrack track) {
        return ReportLayouts.subtitle(ReportLabels.executionPackage(track.executionPackageId(), track.executionPackageName()),
                ReportLabels.track(track.trackId(), track.trackName()));
    }

    static Ribbon ribbon(MapTrack track) {
        return new Ribbon(nameOf(track), ReportLayouts.subtitle(ReportLayouts.percent(track.ratio()), track.figures().openDefects() + " open"),
                track.poles().stream().map(pole -> ReportLabels.toneOf(pole.state())).toList(), pins(track.defects()));
    }

    static TrackDiagram diagram(MapTrack track) {
        return new TrackDiagram(nameOf(track), ReportLayouts.subtitle(track.figures().checked() + " of " + track.figures().assets() + " checked",
                        track.figures().openDefects() + " open defects", track.figures().resolvedDefects() + " resolved"),
                track.poles().stream().map(TrackFigures::pole).toList(),
                track.equipment().stream().filter(item -> item.position() != null).map(TrackFigures::equipment).toList(),
                track.stations().stream().map(station -> new Zone(ReportLabels.station(station.stationId(), station.name(), station.fullName()),
                        station.from().doubleValue(), station.to().doubleValue())).toList(),
                pins(track.defects().stream().filter(MapDefect::matches).toList()));
    }

    /**
     * Solo el trozo de la via donde hay algo que case: pedir una estacion o un tramo de kp e imprimir la via entera
     * apagada no le sirve a nadie. Sin nada que case en ella, la via sin postes.
     */
    static MapTrack cropped(MapTrack track) {
        IntStream matching = IntStream.range(0, track.poles().size()).filter(index -> track.poles().get(index).matches());
        List<Integer> indexes = matching.boxed().toList();
        int first = indexes.isEmpty() ? 0 : Math.max(0, indexes.getFirst() - CONTEXT_POLES);
        int last = indexes.isEmpty() ? -1 : Math.min(track.poles().size() - 1, indexes.getLast() + CONTEXT_POLES);
        BigDecimal offset = BigDecimal.valueOf(first);
        Predicate<BigDecimal> isInside = position -> position != null && position.doubleValue() > first - 1 && position.doubleValue() < last + 1;
        return new MapTrack(track.trackId(), track.trackName(), track.executionPackageId(), track.executionPackageName(), track.figures(), track.ratio(),
                track.stations().stream()
                        .filter(station -> station.from().doubleValue() < last + 1 && station.to().doubleValue() > first - 1)
                        .map(station -> station.movedBy(offset.negate())).toList(),
                track.poles().subList(first, last + 1),
                track.equipment().stream().filter(item -> isInside.test(item.position())).map(item -> item.movedBy(offset.negate())).toList(),
                track.defects().stream().filter(defect -> isInside.test(defect.position())).map(defect -> defect.movedBy(offset.negate())).toList());
    }

    private static Pole pole(MapPole pole) {
        return new Pole(pole.name(), pole.kp() == null ? "" : ReportLayouts.kp(pole.kp()),
                pole.cantilevers() == null ? DEFAULT_CANTILEVERS : pole.cantilevers(), ReportLabels.toneOf(pole.state()), !pole.matches());
    }

    private static Equipment equipment(MapEquipment item) {
        return new Equipment(item.type() == CatenaryAssetType.DISCONNECTOR ? EquipmentKind.DISCONNECTOR : EquipmentKind.SECTION_INSULATOR,
                item.name(), item.position().doubleValue(), ReportLabels.toneOf(item.state()), !item.matches());
    }

    /** Un punto por sitio con defectos: del color del mas grave de los abiertos o, si no queda ninguno, del mas grave. */
    private static List<Pin> pins(Collection<MapDefect> defects) {
        return defects.stream()
                .filter(defect -> defect.position() != null)
                .collect(Collectors.groupingBy(MapDefect::position, TreeMap::new, Collectors.toList()))
                .entrySet().stream()
                .map(entry -> pin(entry.getKey(), entry.getValue()))
                .toList();
    }

    private static Pin pin(BigDecimal position, List<MapDefect> defects) {
        MapDefect worst = defects.stream().max(Comparator.comparing(MapDefect::open).thenComparing(MapDefect::severity)).orElseThrow();
        return new Pin(position.doubleValue(), ReportLabels.toneOf(worst.severity()), worst.open(), defects.size(),
                defects.stream().map(MapDefect::code).toList());
    }

    // ----------------------------------------------------------------------------------- defectos

    /** Los defectos que casan de unas vias, cada uno una vez: primero los abiertos y, de ellos, los mas graves y los mas viejos. */
    static ReportDocument.Table defectTable(List<MapTrack> tracks, ReportTime time) {
        record Located(MapTrack track, MapDefect defect) {
        }
        List<List<ReportValue>> rows = tracks.stream()
                .flatMap(track -> track.defects().stream().filter(MapDefect::matches).map(defect -> new Located(track, defect)))
                .collect(Collectors.toMap(located -> located.defect().id(), located -> located, (first, again) -> first))
                .values().stream()
                .sorted(Comparator.comparing((Located located) -> located.defect().open())
                        .thenComparing(located -> located.defect().severity())
                        .thenComparing(located -> located.defect().days()).reversed()
                        .thenComparing(located -> located.defect().code()))
                .map(located -> defectRow(located.track(), located.defect(), time))
                .toList();
        return new ReportDocument.Table(DEFECT_COLUMNS, rows);
    }

    private static List<ReportValue> defectRow(MapTrack track, MapDefect defect, ReportTime time) {
        return List.of(
                ReportValue.text(defect.code()),
                ReportValue.text(ReportLabels.of(defect.severity())),
                ReportValue.text(ReportLabels.situationOf(defect)),
                ReportValue.text(ReportLabels.executionPackage(track.executionPackageId(), track.executionPackageName())),
                ReportValue.text(ReportLabels.track(track.trackId(), track.trackName())),
                ReportValue.text(defect.assetName()),
                ReportValue.text(ReportLabels.singular(defect.assetType())),
                ReportValue.text(ReportLayouts.kp(defect.kp())),
                ReportValue.date(time.day(defect.detectedAt())),
                defect.open() ? ReportValue.EMPTY : ReportValue.date(time.day(defect.resolvedAt())),
                ReportValue.count(defect.days()),
                ReportValue.text(defect.orderCode()),
                ReportValue.text(defect.description()));
    }
}
