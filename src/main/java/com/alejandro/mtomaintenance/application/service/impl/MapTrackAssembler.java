package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapAsset;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapDefect;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapEquipment;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapPole;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapStation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapTrack;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.CheckedAsset;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.FoundDefect;
import com.alejandro.mtomaintenance.application.service.impl.MapAssembler.TrackContent;
import com.alejandro.mtomaintenance.domain.model.NaturalOrder;
import com.alejandro.mtomaintenance.domain.model.TrackAxis;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewDefect;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewTurnout;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Monta una via del mapa: situa cada cosa sobre el eje de sus postes, le pone sus defectos y dice si casa. */
final class MapTrackAssembler {

    private static final Comparator<BigDecimal> ALONG_THE_TRACK = Comparator.nullsLast(Comparator.naturalOrder());

    private final MaintenanceOverview overview;
    private final MaintenanceMapFilter filter;
    private final Map<UUID, List<OverviewTurnout>> turnouts;
    private final Map<String, CheckedAsset> polesBySource;
    private final Map<UUID, List<FoundDefect>> defectsByAsset;

    MapTrackAssembler(MaintenanceOverview overview, MaintenanceMapFilter filter, Map<UUID, List<OverviewTurnout>> turnouts,
                      Map<String, CheckedAsset> polesBySource, Map<UUID, List<FoundDefect>> defectsByAsset) {
        this.overview = overview;
        this.filter = filter;
        this.turnouts = turnouts;
        this.polesBySource = polesBySource;
        this.defectsByAsset = defectsByAsset;
    }

    /** Un activo ya situado, con sus defectos. {@code matches} incluye tener uno de los buscados, si se busca alguno. */
    private record Placed(CheckedAsset checked, BigDecimal position, List<MapDefect> defects, boolean matches) {
    }

    MapTrack assemble(Long trackId, TrackContent content) {
        TrackAxis axis = new TrackAxis(content.poles().stream().map(pole -> pole.asset().startKp()).toList());
        Map<UUID, BigDecimal> positions = positions(trackId, content, axis);
        List<MapStation> stations = stations(content.equipment(), positions);
        MapMatcher matcher = MapMatcher.of(filter, stations);

        List<Placed> placedPoles = place(content.poles(), positions, matcher);
        List<Placed> placedEquipment = place(content.equipment(), positions, matcher);
        List<MapPole> poles = placedPoles.stream().map(this::pole).toList();
        List<MapEquipment> equipment = placedEquipment.stream()
                .map(placed -> equipment(placed, trackId))
                .sorted(Comparator.comparing(MapEquipment::position, ALONG_THE_TRACK).thenComparing(MapEquipment::name, NaturalOrder.INSTANCE))
                .toList();
        List<MapDefect> defects = Stream.of(
                        placedPoles.stream().flatMap(placed -> placed.defects().stream()),
                        placedEquipment.stream().flatMap(placed -> placed.defects().stream()),
                        content.loose().stream().map(found -> looseDefect(found, axis, matcher)))
                .flatMap(Function.identity())
                .sorted(Comparator.comparing(MapDefect::position, ALONG_THE_TRACK).thenComparing(MapDefect::code))
                .toList();

        List<MapAsset> assets = Stream.<MapAsset>concat(poles.stream(), equipment.stream()).toList();
        MapFigures figures = MapAssembler.figures(assets, defects);
        Long executionPackageId = packageOf(content);
        return new MapTrack(trackId, overview.names().ofTrack(trackId), executionPackageId, overview.names().ofPackage(executionPackageId),
                figures, Ratios.of(figures.checked(), figures.assets()), stations, poles, equipment, defects);
    }

    // ------------------------------------------------------------------------------------ donde esta

    /** La posicion de cada activo: un poste, su puesto en la fila; lo demas, donde caiga sobre ellos. */
    private Map<UUID, BigDecimal> positions(Long trackId, TrackContent content, TrackAxis axis) {
        Map<UUID, BigDecimal> positions = new HashMap<>();
        for (int index = 0; index < content.poles().size(); index++) {
            positions.put(content.poles().get(index).asset().id(), BigDecimal.valueOf(index));
        }
        content.equipment().forEach(checked -> {
            CheckedAsset pole = poleOf(checked.asset());
            positions.put(checked.asset().id(), pole == null ? positionOnTheAxis(checked.asset(), trackId, axis) : positions.get(pole.asset().id()));
        });
        return positions;
    }

    /** Un aislador, en su aguja de esta via, porque su kp puede ser el de la otra; lo demas, en su kp. */
    private BigDecimal positionOnTheAxis(OverviewAsset asset, Long trackId, TrackAxis axis) {
        return turnouts.getOrDefault(asset.id(), List.of()).stream()
                .filter(turnout -> turnout.trackId().equals(trackId))
                .map(turnout -> axis.position(turnout.kp()))
                .filter(Objects::nonNull)
                .findFirst()
                .orElseGet(() -> axis.position(asset.startKp()));
    }

    private CheckedAsset poleOf(OverviewAsset asset) {
        return asset.profileSourceId() == null ? null : polesBySource.get(asset.profileSourceId());
    }

    /** Cada estacion, de lo primero a lo ultimo de lo suyo que se sabe donde cae, en el orden de la via. */
    private List<MapStation> stations(List<CheckedAsset> equipment, Map<UUID, BigDecimal> positions) {
        Map<Long, List<BigDecimal>> placed = equipment.stream()
                .filter(checked -> checked.asset().stationId() != null && positions.get(checked.asset().id()) != null)
                .collect(Collectors.groupingBy(checked -> checked.asset().stationId(),
                        Collectors.mapping(checked -> positions.get(checked.asset().id()), Collectors.toList())));
        return placed.entrySet().stream()
                .map(entry -> new MapStation(entry.getKey(), overview.names().ofStation(entry.getKey()),
                        overview.names().fullNameOfStation(entry.getKey()), Collections.min(entry.getValue()), Collections.max(entry.getValue())))
                .sorted(Comparator.comparing(MapStation::from).thenComparing(MapStation::to).thenComparing(MapStation::stationId))
                .toList();
    }

    /** El paquete de la via lo dicen sus postes; sin ninguno, lo que haya en ella. */
    private static Long packageOf(TrackContent content) {
        return Stream.of(content.poles().stream().map(checked -> checked.asset().executionPackageId()),
                        content.equipment().stream().map(checked -> checked.asset().executionPackageId()),
                        content.loose().stream().map(found -> found.defect().executionPackageId()))
                .flatMap(Function.identity())
                .filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    // --------------------------------------------------------------------------------------- que es

    private List<Placed> place(List<CheckedAsset> assets, Map<UUID, BigDecimal> positions, MapMatcher matcher) {
        List<Placed> placed = new ArrayList<>();
        for (CheckedAsset checked : assets) {
            BigDecimal position = positions.get(checked.asset().id());
            boolean itself = matcher.matches(checked, position);
            List<MapDefect> defects = defectsByAsset.getOrDefault(checked.asset().id(), List.of()).stream()
                    .map(found -> defect(found, position, itself && matcher.isWanted(found)))
                    .toList();
            placed.add(new Placed(checked, position, defects,
                    itself && (!filter.asksForDefects() || defects.stream().anyMatch(MapDefect::matches))));
        }
        return placed;
    }

    private MapDefect looseDefect(FoundDefect found, TrackAxis axis, MapMatcher matcher) {
        BigDecimal position = axis.position(found.defect().kp());
        return defect(found, position, matcher.matches(found, position));
    }

    private MapPole pole(Placed placed) {
        OverviewAsset asset = placed.checked().asset();
        return new MapPole(asset.id(), asset.sourceEntityId(), asset.name(), asset.startKp(), asset.cantileverCount(), asset.sectioning(),
                placed.checked().state(), placed.checked().lastCheckedOn(), dueOn(asset), placed.matches());
    }

    private MapEquipment equipment(Placed placed, Long trackId) {
        OverviewAsset asset = placed.checked().asset();
        CheckedAsset pole = poleOf(asset);
        return new MapEquipment(asset.id(), asset.sourceEntityId(), asset.type(), asset.name(), asset.startKp(), placed.position(),
                pole == null ? null : pole.asset().id(), !Objects.equals(trackId, asset.trackId()), asset.installationType(),
                placed.checked().state(), placed.checked().lastCheckedOn(), dueOn(asset), placed.matches());
    }

    private static MapDefect defect(FoundDefect found, BigDecimal position, boolean matches) {
        OverviewDefect defect = found.defect();
        return new MapDefect(defect.id(), defect.code(), defect.severity(), defect.status(), found.open(), defect.description(),
                defect.detectedAt(), defect.resolvedAt(), found.days(), defect.repairPlannedDate(), defect.assetId(), defect.assetName(),
                defect.assetType(), defect.kp(), position, defect.orderId(), defect.orderCode(), matches);
    }

    private LocalDate dueOn(OverviewAsset asset) {
        if (asset.preventiveIntervalDays() == null || asset.lastPreventiveCompletedAt() == null) {
            return null;
        }
        return LocalDate.ofInstant(asset.lastPreventiveCompletedAt(), overview.zone()).plusDays(asset.preventiveIntervalDays());
    }
}
