package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.domain.model.ReportPeriod;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository.InfrastructureName;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository.OverviewDefect;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * Lo que paso en un ambito durante un periodo, ya juzgado: como esta la revision de cada activo y si cada defecto
 * seguia abierto. Es lo que comparten el panel y el mapa; lo construye {@link MaintenanceOverviewReader}, que es donde
 * estan las reglas.
 */
record MaintenanceOverview(ReportPeriod period, LocalDate today, ZoneId zone, List<CheckedAsset> assets, List<FoundDefect> defects, Names names) {

    /** @param lastCheckedOn la ultima vez que se reviso, hasta el final del periodo; nula si nunca */
    record CheckedAsset(OverviewAsset asset, AssetCheckState state, LocalDate lastCheckedOn) {

        boolean isChecked() {
            return state == AssetCheckState.CHECKED;
        }
    }

    /**
     * @param open             si seguia abierto al acabar el periodo; si no, se resolvio dentro de el
     * @param detectedInPeriod falso si ya estaba abierto al empezar
     * @param days             los que lleva abierto, o los que se tardo en resolverlo
     */
    record FoundDefect(OverviewDefect defect, boolean open, boolean detectedInPeriod, LocalDate detectedOn, LocalDate resolvedOn, long days) {
    }

    /** Los nombres de mto-configuration que se conocen; sin el, nulo, y quien lo escribe usa el id. */
    record Names(Map<Long, InfrastructureName> packages, Map<Long, InfrastructureName> tracks, Map<Long, InfrastructureName> stations) {

        String ofPackage(Long id) {
            return nameIn(packages, id);
        }

        String ofTrack(Long id) {
            return nameIn(tracks, id);
        }

        String ofStation(Long id) {
            return nameIn(stations, id);
        }

        String fullNameOfStation(Long id) {
            InfrastructureName station = stations.get(id);
            return station == null ? null : station.fullName();
        }

        private static String nameIn(Map<Long, InfrastructureName> names, Long id) {
            InfrastructureName found = names.get(id);
            return found == null ? null : found.name();
        }
    }
}
