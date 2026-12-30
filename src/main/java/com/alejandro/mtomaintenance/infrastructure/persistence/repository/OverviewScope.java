package com.alejandro.mtomaintenance.infrastructure.persistence.repository;

import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import jakarta.persistence.TypedQuery;

import java.util.List;

/**
 * De que se habla en el panel y en el mapa: un paquete, unas vias o, sin nada, toda la obra. Es la condicion comun de
 * las consultas de {@link MaintenanceOverviewRepository} sobre el activo {@code asset}.
 *
 * <p>En una via entra lo suyo, lo que la une con otra (como en los demas informes) y el seccionador que cuelga de uno
 * de sus postes aunque maniobre otra ({@code own_track}, V14): esta dibujado en ese poste.</p>
 *
 * @param executionPackageId nulo, cualquiera
 * @param trackIds           vacio, todas
 */
public record OverviewScope(Long executionPackageId, List<Long> trackIds) {

    private static final String OF_THE_PACKAGE = """
            where (:executionPackageId is null or asset.executionPackageId = :executionPackageId)
            """;

    private static final String ON_THE_TRACKS = """
              and (asset.trackId in :trackIds
                   or asset.connectedTrackId in :trackIds
                   or (asset.ownTrack = true and exists (
                           select 1 from CatenaryAsset pole
                           where pole.type = :profile
                             and pole.sourceService = asset.sourceService
                             and pole.sourceEntityId = asset.profileSourceId
                             and pole.trackId in :trackIds)))
            """;

    public OverviewScope {
        trackIds = List.copyOf(trackIds);
    }

    /** El {@code where} de la consulta, al que se le añaden condiciones con {@code and}. */
    String condition() {
        return trackIds.isEmpty() ? OF_THE_PACKAGE : OF_THE_PACKAGE + ON_THE_TRACKS;
    }

    <T> TypedQuery<T> bind(TypedQuery<T> query) {
        query.setParameter("executionPackageId", executionPackageId);
        if (!trackIds.isEmpty()) {
            query.setParameter("trackIds", trackIds);
            query.setParameter("profile", CatenaryAssetType.PROFILE);
        }
        return query;
    }
}
