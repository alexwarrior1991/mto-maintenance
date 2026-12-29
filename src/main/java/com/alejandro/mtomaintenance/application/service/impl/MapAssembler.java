package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapAsset;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapDefect;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapTrack;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.CheckedAsset;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.FoundDefect;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewTurnout;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Reparte lo leido por vias; cada una la monta {@link MapTrackAssembler}. */
final class MapAssembler {

    private final MaintenanceOverview overview;
    private final MaintenanceMapFilter filter;
    private final Map<UUID, List<OverviewTurnout>> turnouts;
    /** Los perfiles por su id de origen: de quien cuelga cada seccionador. */
    private final Map<String, CheckedAsset> polesBySource;
    private final Map<UUID, List<FoundDefect>> defectsByAsset;

    MapAssembler(MaintenanceOverview overview, List<OverviewTurnout> turnouts, MaintenanceMapFilter filter) {
        this.overview = overview;
        this.filter = filter;
        this.turnouts = turnouts.stream().collect(Collectors.groupingBy(OverviewTurnout::assetId));
        this.polesBySource = overview.assets().stream()
                .filter(checked -> isPole(checked) && checked.asset().sourceEntityId() != null)
                .collect(Collectors.toMap(checked -> checked.asset().sourceEntityId(), Function.identity(), (one, other) -> one));
        this.defectsByAsset = overview.defects().stream().collect(Collectors.groupingBy(found -> found.defect().assetId()));
    }

    /**
     * Lo que se dibuja en una via.
     *
     * @param loose los defectos que no son de nada dibujado: los de un tramo y los de un activo desactivado
     */
    record TrackContent(List<CheckedAsset> poles, List<CheckedAsset> equipment, List<FoundDefect> loose) {

        TrackContent() {
            this(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }
    }

    MaintenanceMapResponse assemble(Instant generatedAt) {
        MapTrackAssembler trackAssembler = new MapTrackAssembler(overview, filter, turnouts, polesBySource, defectsByAsset);
        List<MapTrack> tracks = contentByTrack().entrySet().stream()
                .map(entry -> trackAssembler.assemble(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(track -> new TrackKey(track.executionPackageId(), track.trackId()), TrackKey.byName(overview.names())))
                .toList();
        List<MapAsset> assets = tracks.stream().flatMap(MapAssembler::assetsOf).toList();
        List<MapDefect> defects = tracks.stream().flatMap(track -> track.defects().stream()).toList();
        return new MaintenanceMapResponse(generatedAt, overview.period().from(), overview.period().to(),
                figures(assets.stream().filter(MapAsset::matches).toList(), defects.stream().filter(MapDefect::matches).toList()),
                figures(assets, defects), tracks);
    }

    private static Stream<MapAsset> assetsOf(MapTrack track) {
        return Stream.concat(track.poles().stream(), track.equipment().stream());
    }

    /** Cada cosa una vez, aunque este dibujada en dos vias. */
    static MapFigures figures(Collection<? extends MapAsset> assets, Collection<MapDefect> defects) {
        Map<UUID, AssetCheckState> states = new LinkedHashMap<>();
        assets.forEach(asset -> states.put(asset.id(), asset.state()));
        Map<UUID, Boolean> open = new LinkedHashMap<>();
        defects.forEach(defect -> open.put(defect.id(), defect.open()));
        long checked = states.values().stream().filter(AssetCheckState.CHECKED::equals).count();
        long inProgress = states.values().stream().filter(AssetCheckState.IN_PROGRESS::equals).count();
        long openDefects = open.values().stream().filter(Boolean::booleanValue).count();
        return new MapFigures(states.size(), checked, inProgress, states.size() - checked - inProgress, openDefects, open.size() - openDefects);
    }

    private Map<Long, TrackContent> contentByTrack() {
        Map<Long, TrackContent> content = new LinkedHashMap<>();
        for (CheckedAsset checked : overview.assets()) {
            for (Long track : tracksOf(checked.asset())) {
                TrackContent own = content.computeIfAbsent(track, ignored -> new TrackContent());
                (isPole(checked) ? own.poles() : own.equipment()).add(checked);
            }
        }
        Set<UUID> drawn = overview.assets().stream().map(checked -> checked.asset().id()).collect(Collectors.toSet());
        overview.defects().stream()
                .filter(found -> !drawn.contains(found.defect().assetId()) && isAskedFor(found.defect().trackId()))
                .forEach(found -> content.computeIfAbsent(found.defect().trackId(), ignored -> new TrackContent()).loose().add(found));
        return content;
    }

    /**
     * Las vias en las que se dibuja algo, de las pedidas: un seccionador en un poste, en la de su poste aunque maniobre
     * otra; lo demas, en la suya; y un aislador, tambien en la que une con ella. Lo que no es de ninguna via (un
     * seccionador que solo tiene estacion) va aparte, en la clave nula: no se puede situar, pero se revisa igual.
     */
    private Set<Long> tracksOf(OverviewAsset asset) {
        CheckedAsset pole = asset.profileSourceId() == null ? null : polesBySource.get(asset.profileSourceId());
        Set<Long> tracks = new LinkedHashSet<>();
        tracks.add(pole == null ? asset.trackId() : pole.asset().trackId());
        if (asset.type() == CatenaryAssetType.SECTION_INSULATOR && asset.connectedTrackId() != null) {
            tracks.add(asset.connectedTrackId());
        }
        tracks.removeIf(track -> !isAskedFor(track));
        return tracks;
    }

    private boolean isAskedFor(Long trackId) {
        return filter.trackIds().isEmpty() || (trackId != null && filter.trackIds().contains(trackId));
    }

    private static boolean isPole(CheckedAsset checked) {
        return checked.asset().type() == CatenaryAssetType.PROFILE;
    }
}
