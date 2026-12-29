package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressFigures;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.CheckedAsset;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.domain.model.TrackAxis;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;

/** Las cuentas del avance: cuantos activos hay en cada estado y los kilometros que cubren. */
final class ProgressStatistics {

    private static final int METRES_TO_KILOMETRES = 3;

    private ProgressStatistics() {
    }

    static ProgressFigures of(List<CheckedAsset> assets) {
        long checked = count(assets, AssetCheckState.CHECKED);
        long inProgress = count(assets, AssetCheckState.IN_PROGRESS);
        Distance distance = distance(assets);
        return new ProgressFigures(assets.size(), checked, inProgress, assets.size() - checked - inProgress,
                Ratios.of(checked, assets.size()), kilometres(distance.covered()), kilometres(distance.total()));
    }

    static long count(Collection<CheckedAsset> assets, AssetCheckState state) {
        return assets.stream().filter(asset -> asset.state() == state).count();
    }

    /** Metros de via: los de los vanos de los postes revisados, y los de todos. */
    private record Distance(BigDecimal covered, BigDecimal total) {

        private static final Distance NONE = new Distance(BigDecimal.ZERO, BigDecimal.ZERO);

        private Distance plus(Distance other) {
            return new Distance(covered.add(other.covered), total.add(other.total));
        }
    }

    private static Distance distance(List<CheckedAsset> assets) {
        return assets.stream()
                .filter(asset -> asset.asset().type() == CatenaryAssetType.PROFILE && asset.asset().trackId() != null)
                .collect(Collectors.groupingBy(asset -> asset.asset().trackId(), LinkedHashMap::new, Collectors.toList()))
                .values().stream()
                .map(ProgressStatistics::distanceOfTrack)
                .reduce(Distance.NONE, Distance::plus);
    }

    /** Cada poste cuenta su vano, hasta el siguiente de su via; el ultimo y un salto de la kilometracion, ninguno. */
    private static Distance distanceOfTrack(List<CheckedAsset> poles) {
        TrackAxis axis = new TrackAxis(poles.stream().map(pole -> pole.asset().startKp()).toList());
        BigDecimal covered = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        for (int index = 0; index < poles.size(); index++) {
            BigDecimal span = axis.spanAfter(index);
            if (span == null) {
                continue;
            }
            total = total.add(span);
            if (poles.get(index).isChecked()) {
                covered = covered.add(span);
            }
        }
        return new Distance(covered, total);
    }

    private static BigDecimal kilometres(BigDecimal metres) {
        return metres.movePointLeft(METRES_TO_KILOMETRES).setScale(METRES_TO_KILOMETRES, RoundingMode.HALF_UP);
    }
}
