package com.alejandro.mtomaintenance.application.dto.report;

import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectStatus;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.SectionInsulatorInstallation;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * El mapa de mantenimiento: cada via con sus postes en el orden fisico, sus seccionadores y sus aisladores de
 * seccion, como va la revision de cada uno y los defectos que tiene.
 *
 * <p>Las posiciones son sobre el eje de los postes de su via: el poste {@code i} de {@code poles} esta en {@code i},
 * y lo demas cae entre dos segun su kp ({@code 12.4}). {@code sourceEntityId} es el id de cada cosa en
 * mto-configuration, que es con lo que se casa con su esquema (mensulas, hilo, estaciones).</p>
 *
 * <p>Los filtros no quitan nada: cada cosa dice si casa con ellos ({@code matches}), para que quien dibuja apague lo
 * demas sin perder donde esta. Los totales del principio son de lo que casa.</p>
 */
public record MaintenanceMapResponse(
        Instant generatedAt,
        LocalDate from,
        LocalDate to,
        MapFigures matching,
        MapFigures total,
        List<MapTrack> tracks
) {

    /** Los recuentos: cada activo una vez, aunque este en dos vias. {@code checked + inProgress + pending = assets}. */
    public record MapFigures(long assets, long checked, long inProgress, long pending, long openDefects, long resolvedDefects) {
    }

    /**
     * Una via; con {@code trackId} nulo, lo que no es de ninguna (un seccionador que solo tiene estacion).
     *
     * @param poles     sus perfiles, en el orden fisico
     * @param equipment sus seccionadores y sus aisladores, tambien los que la unen con otra via
     */
    public record MapTrack(Long trackId, String trackName, Long executionPackageId, String executionPackageName, MapFigures figures,
                           BigDecimal ratio, List<MapStation> stations, List<MapPole> poles, List<MapEquipment> equipment,
                           List<MapDefect> defects) {
    }

    /** Lo que se revisa y se dibuja: un poste, un seccionador o un aislador. */
    public interface MapAsset {

        UUID id();

        AssetCheckState state();

        boolean matches();
    }

    /** Una estacion en la via: de lo primero a lo ultimo de lo suyo (sus seccionadores y sus aisladores). */
    public record MapStation(Long stationId, String name, String fullName, BigDecimal from, BigDecimal to) {

        /** La misma, con el eje corrido: es como se dibuja un trozo de una via. */
        public MapStation movedBy(BigDecimal offset) {
            return new MapStation(stationId, name, fullName, from.add(offset), to.add(offset));
        }
    }

    /**
     * Un perfil.
     *
     * @param cantilevers cuantas mensulas lleva; nulo si no se sabe
     * @param lastCheckedOn la ultima vez que se reviso, hasta el final del periodo; nulo si nunca
     * @param dueOn cuando le vuelve a tocar, si tiene intervalo de preventivo y ya se hizo alguno
     */
    public record MapPole(UUID id, String sourceEntityId, String name, BigDecimal kp, Integer cantilevers, String sectioning,
                          AssetCheckState state, LocalDate lastCheckedOn, LocalDate dueOn, boolean matches) implements MapAsset {
    }

    /**
     * Un seccionador o un aislador de seccion.
     *
     * @param position donde cae sobre el eje de los postes; nula si su kp no es de esta via
     * @param poleId   el perfil del que cuelga un seccionador; nulo sin poste
     * @param connects verdadero si es de otra via y une esta con ella
     */
    public record MapEquipment(UUID id, String sourceEntityId, CatenaryAssetType type, String name, BigDecimal kp, BigDecimal position,
                               UUID poleId, boolean connects, SectionInsulatorInstallation installationType, AssetCheckState state,
                               LocalDate lastCheckedOn, LocalDate dueOn, boolean matches) implements MapAsset {

        public MapEquipment movedBy(BigDecimal offset) {
            return new MapEquipment(id, sourceEntityId, type, name, kp, position.add(offset), poleId, connects, installationType, state,
                    lastCheckedOn, dueOn, matches);
        }
    }

    /**
     * Un defecto que estuvo abierto en el periodo.
     *
     * @param open verdadero si seguia abierto al acabar el periodo
     * @param days los que lleva abierto, o los que se tardo en resolverlo
     */
    public record MapDefect(UUID id, String code, DefectSeverity severity, DefectStatus status, boolean open, String description,
                            Instant detectedAt, Instant resolvedAt, long days, LocalDate repairPlannedDate, UUID assetId, String assetName,
                            CatenaryAssetType assetType, BigDecimal kp, BigDecimal position, UUID orderId, String orderCode, boolean matches) {

        public MapDefect movedBy(BigDecimal offset) {
            return new MapDefect(id, code, severity, status, open, description, detectedAt, resolvedAt, days, repairPlannedDate, assetId, assetName,
                    assetType, kp, position.add(offset), orderId, orderCode, matches);
        }
    }
}
