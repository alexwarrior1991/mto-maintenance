package com.alejandro.mtomaintenance.application.dto.report;

import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Lo que se pide del mapa. El paquete, las vias y el periodo dicen que se trae; lo demas, que casa. Lo que no se
 * dice no filtra.
 *
 * @param stationId   lo de una estacion: sus seccionadores y sus aisladores, y los postes de su tramo en cada via
 * @param severities  solo lo que tiene un defecto de alguna de estas gravedades
 * @param defects     solo lo que tiene un defecto abierto, o resuelto en el periodo, o de cualquiera de los dos
 */
public record MaintenanceMapFilter(
        Long executionPackageId,
        List<Long> trackIds,
        LocalDate from,
        LocalDate to,
        Long stationId,
        Set<CatenaryAssetType> assetTypes,
        Set<AssetCheckState> states,
        Set<DefectSeverity> severities,
        DefectSituation defects,
        BigDecimal fromKp,
        BigDecimal toKp
) {

    /** Que defectos se buscan. */
    public enum DefectSituation {
        ANY,
        OPEN,
        RESOLVED
    }

    public MaintenanceMapFilter {
        trackIds = trackIds == null ? List.of() : List.copyOf(trackIds);
        assetTypes = assetTypes == null ? Set.of() : Set.copyOf(assetTypes);
        states = states == null ? Set.of() : Set.copyOf(states);
        severities = severities == null ? Set.of() : Set.copyOf(severities);
    }

    /** El mapa entero de un ambito, sin buscar nada en el. */
    public static MaintenanceMapFilter of(Long executionPackageId, List<Long> trackIds, LocalDate from, LocalDate to) {
        return new MaintenanceMapFilter(executionPackageId, trackIds, from, to, null, null, null, null, null, null, null);
    }

    /** Si se busca algo de los defectos: entonces solo casa lo que tiene uno asi. */
    public boolean asksForDefects() {
        return defects != null || !severities.isEmpty();
    }
}
