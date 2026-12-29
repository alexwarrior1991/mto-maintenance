package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter.DefectSituation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapStation;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.CheckedAsset;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.FoundDefect;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/**
 * Que casa con lo que se busca en el mapa, dentro de una via.
 *
 * @param station el tramo en esta via de la estacion pedida; nulo si no se pide ninguna o no esta aqui
 */
record MapMatcher(MaintenanceMapFilter filter, MapStation station) {

    static MapMatcher of(MaintenanceMapFilter filter, List<MapStation> stationsOfTheTrack) {
        return new MapMatcher(filter, stationsOfTheTrack.stream()
                .filter(station -> station.stationId().equals(filter.stationId()))
                .findFirst().orElse(null));
    }

    /** Un activo, por lo que es, como esta y donde esta. Que tenga un defecto de los buscados es aparte. */
    boolean matches(CheckedAsset checked, BigDecimal position) {
        return admits(filter.assetTypes(), checked.asset().type())
                && admits(filter.states(), checked.state())
                && isInStation(checked.asset().stationId(), position)
                && isInRange(checked.asset().startKp(), checked.asset().endKp());
    }

    /** Un defecto que no es de nada dibujado (el de un tramo): no tiene estado de revision, asi que pedir uno lo deja fuera. */
    boolean matches(FoundDefect found, BigDecimal position) {
        return isWanted(found)
                && filter.states().isEmpty()
                && admits(filter.assetTypes(), found.defect().assetType())
                && isInStation(found.defect().stationId(), position)
                && isInRange(found.defect().kp(), found.defect().kp());
    }

    /** Si es de los defectos que se buscan, este donde este. */
    boolean isWanted(FoundDefect found) {
        return admits(filter.severities(), found.defect().severity()) && isInSituation(found);
    }

    private boolean isInSituation(FoundDefect found) {
        return filter.defects() == null || filter.defects() == DefectSituation.ANY
                || found.open() == (filter.defects() == DefectSituation.OPEN);
    }

    /** Lo de la estacion, y lo que cae dentro de su tramo: los postes no dicen de que estacion son. */
    private boolean isInStation(Long stationId, BigDecimal position) {
        if (filter.stationId() == null || filter.stationId().equals(stationId)) {
            return true;
        }
        return station != null && position != null
                && position.compareTo(station.from()) >= 0 && position.compareTo(station.to()) <= 0;
    }

    /** Un rango pedido deja fuera lo que no tiene kp: no se sabe donde esta. */
    private boolean isInRange(BigDecimal startKp, BigDecimal endKp) {
        BigDecimal end = endKp == null ? startKp : endKp;
        return (filter.fromKp() == null || (end != null && end.compareTo(filter.fromKp()) >= 0))
                && (filter.toKp() == null || (startKp != null && startKp.compareTo(filter.toKp()) <= 0));
    }

    private static <T> boolean admits(Collection<T> wanted, T value) {
        return wanted.isEmpty() || wanted.contains(value);
    }
}
