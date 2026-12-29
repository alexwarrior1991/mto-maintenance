package com.alejandro.mtomaintenance.infrastructure.persistence.repository;

import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CatenaryAssetRepository extends JpaRepository<CatenaryAsset, UUID>, JpaSpecificationExecutor<CatenaryAsset> {

    Optional<CatenaryAsset> findByCode(String code);

    boolean existsByCode(String code);

    /**
     * El activo sincronizado de una entidad del origen. El tipo es parte de la clave (V26): en
     * mto-configuration cada entidad tiene su propia secuencia, y las tres empiezan en 1, asi que el
     * perfil 5, el seccionador 5 y el aislador 5 existen a la vez y son tres activos.
     */
    Optional<CatenaryAsset> findBySourceServiceAndTypeAndSourceEntityId(
            String sourceService, CatenaryAssetType type, String sourceEntityId);

    /** Perfiles habilitados de una via entre dos puntos kilometricos, en orden de kp: el preventivo perfil a perfil. */
    @Query("""
            select asset
            from CatenaryAsset asset
            where asset.type = :type
              and asset.enabled = true
              and asset.trackId = :trackId
              and asset.startKp >= :fromKp
              and asset.startKp <= :toKp
            order by asset.startKp asc, asset.code asc
            """)
    List<CatenaryAsset> findEnabledByTypeOnTrackBetween(
            @Param("type") CatenaryAssetType type,
            @Param("trackId") Long trackId,
            @Param("fromKp") BigDecimal fromKp,
            @Param("toKp") BigDecimal toKp
    );

    /**
     * Activos habilitados de un tipo que tocan un tramo, en orden de kp: los de la via y los de otra
     * via que conectan con ella, porque estan sobre las dos. Es la de los aisladores de seccion, que
     * guardan un rango (su kp y los de sus agujas): entran si ese rango se solapa con el del tramo,
     * no solo si empieza dentro, y sin kp no se sabe donde estan y no entran. El tipo va como
     * parametro y no como literal JPQL, por lo mismo que en {@code MaintenanceReportRepository}.
     */
    @Query("""
            select asset
            from CatenaryAsset asset
            where asset.type = :type
              and asset.enabled = true
              and (asset.trackId = :trackId or asset.connectedTrackId = :trackId)
              and asset.startKp <= :toKp
              and asset.endKp >= :fromKp
            order by asset.startKp asc, asset.code asc
            """)
    List<CatenaryAsset> findEnabledByTypeTouchingSection(
            @Param("type") CatenaryAssetType type,
            @Param("trackId") Long trackId,
            @Param("fromKp") BigDecimal fromKp,
            @Param("toKp") BigDecimal toKp
    );

    /**
     * Lo que encaja en una seleccion de un preventivo: activos habilitados de un tipo, en una via (la
     * suya o la conectada: un aislador o un seccionador que une dos esta en las dos; un perfil no
     * tiene via conectada), en un rango de kp que se solapa con el suyo, de una estacion y de un EP.
     * Cada filtro a null no filtra. Un rango pedido deja fuera lo que no tiene kp, porque no se sabe
     * donde esta; sin rango entra. Un perfil esta en un punto, asi que el solape es estar dentro.
     * En el orden en que se recorre: por via, kp y codigo.
     */
    @Query("""
            select asset
            from CatenaryAsset asset
            where asset.type = :type
              and asset.enabled = true
              and (:trackId is null or asset.trackId = :trackId or asset.connectedTrackId = :trackId)
              and (:fromKp is null or coalesce(asset.endKp, asset.startKp) >= :fromKp)
              and (:toKp is null or asset.startKp <= :toKp)
              and (:stationId is null or asset.stationId = :stationId)
              and (:executionPackageId is null or asset.executionPackageId = :executionPackageId)
            order by asset.trackId asc nulls last, asset.startKp asc nulls last, asset.code asc
            """)
    List<CatenaryAsset> findEnabledForGeneration(
            @Param("type") CatenaryAssetType type,
            @Param("trackId") Long trackId,
            @Param("fromKp") BigDecimal fromKp,
            @Param("toKp") BigDecimal toKp,
            @Param("stationId") Long stationId,
            @Param("executionPackageId") Long executionPackageId
    );

    /**
     * Un cerrojo de aviso de PostgreSQL ligado a la transaccion en curso: {@code true} si esta
     * transaccion lo tiene, {@code false} si otra lo tenia ya (no se espera). Se suelta solo al
     * terminar la transaccion. Es lo que reparte un trabajo diario entre varias instancias sin una
     * tabla de arrendamientos: la que lo consigue trabaja, las demas no hacen nada.
     */
    @Query(value = "select pg_try_advisory_xact_lock(:key)", nativeQuery = true)
    boolean tryAdvisoryTransactionLock(@Param("key") long key);

    /**
     * Alta o actualizacion desde un evento de datos maestros. La marca de agua se compara DENTRO del
     * where: un evento mas antiguo que lo aplicado no toca la fila (devuelve 0), y dos entregas
     * concurrentes no pueden pisarse. Sin numero de secuencia se aplica y se conserva la marca.
     * Nunca leer-y-escribir. Al ser SQL nativo no deja revision de Envers.
     *
     * <p>La fila es la de {@code (source_service, type, source_entity_id)} (V26): el id del origen
     * solo es unico dentro de su entidad, y con el solo, el seccionador 5 escribia sobre el perfil 5.</p>
     *
     * <p>{@code enabled} del evento va a {@code enabled_at_source}; el efectivo se recalcula sin tocar
     * {@code disabled_locally}, asi que una desactivacion hecha aqui sobrevive a cualquier evento.</p>
     *
     * <p>{@code ownTrack} dice que la via de un seccionador en un poste es suya (V14): la que maniobra
     * cuando no es la del poste. Con el, {@link #inheritLocationOfDisconnector} y
     * {@link #propagateLocationToDisconnectors} le pasan el paquete de su perfil, pero no su via.</p>
     *
     * <p>{@code driveType} es el accionamiento de un seccionador (V16) y {@code disconnectorFunction}, su
     * funcion en el plano (V17); null en todo lo demas. {@code orderInTrack} y {@code cantileverCount}
     * (V31) son de un perfil: su puesto en la via y cuantas mensulas lleva.</p>
     *
     * <p>Todas las escrituras nativas de esta interfaz suben {@code version}: Hibernate no las ve, y
     * sin eso un PUT que leyo antes del evento lo pisaria sin que nadie se enterase.</p>
     */
    @Modifying
    @Query(value = """
            insert into catenary_asset (
                id, code, name, type, execution_package_id, track_id, own_track, connected_track_id, station_id,
                start_kp, end_kp, profile_source_id, sectioning, installation_type, drive_type, disconnector_function,
                order_in_track, cantilever_count,
                source_service, source_entity_id, source_sequence_number, enabled_at_source, enabled,
                created_at, updated_at, created_by, updated_by
            ) values (
                gen_random_uuid(), :code, :name, cast(:type as catenary_asset_type), :executionPackageId, :trackId,
                :ownTrack, :connectedTrackId, :stationId, :startKp, :endKp, :profileSourceId, :sectioning,
                cast(:installationType as section_insulator_installation),
                cast(:driveType as disconnector_drive_type), :disconnectorFunction, :orderInTrack, :cantileverCount,
                :sourceService, :sourceEntityId, :sourceSequenceNumber, :enabled, :enabled, now(), now(), 'system', 'system'
            ) on conflict (source_service, type, source_entity_id) do update
               set code = excluded.code,
                   name = excluded.name,
                   execution_package_id = excluded.execution_package_id,
                   track_id = excluded.track_id,
                   own_track = excluded.own_track,
                   connected_track_id = excluded.connected_track_id,
                   station_id = excluded.station_id,
                   start_kp = excluded.start_kp,
                   end_kp = excluded.end_kp,
                   profile_source_id = excluded.profile_source_id,
                   sectioning = excluded.sectioning,
                   installation_type = excluded.installation_type,
                   drive_type = excluded.drive_type,
                   disconnector_function = excluded.disconnector_function,
                   order_in_track = excluded.order_in_track,
                   cantilever_count = excluded.cantilever_count,
                   enabled_at_source = excluded.enabled_at_source,
                   enabled = excluded.enabled_at_source and not catenary_asset.disabled_locally,
                   source_sequence_number = coalesce(
                       excluded.source_sequence_number, catenary_asset.source_sequence_number),
                   version = catenary_asset.version + 1,
                   updated_at = now()
             where catenary_asset.source_sequence_number is null
                or excluded.source_sequence_number is null
                or excluded.source_sequence_number >= catenary_asset.source_sequence_number
            """, nativeQuery = true)
    int upsertFromMasterData(
            @Param("sourceService") String sourceService,
            @Param("sourceEntityId") String sourceEntityId,
            @Param("code") String code,
            @Param("name") String name,
            @Param("type") String type,
            @Param("executionPackageId") Long executionPackageId,
            @Param("trackId") Long trackId,
            @Param("ownTrack") boolean ownTrack,
            @Param("connectedTrackId") Long connectedTrackId,
            @Param("stationId") Long stationId,
            @Param("startKp") BigDecimal startKp,
            @Param("endKp") BigDecimal endKp,
            @Param("profileSourceId") String profileSourceId,
            @Param("sectioning") String sectioning,
            @Param("installationType") String installationType,
            @Param("driveType") String driveType,
            @Param("disconnectorFunction") String disconnectorFunction,
            @Param("orderInTrack") Integer orderInTrack,
            @Param("cantileverCount") Integer cantileverCount,
            @Param("enabled") boolean enabled,
            @Param("sourceSequenceNumber") Long sourceSequenceNumber
    );

    /**
     * Desactivacion desde un borrado en origen. Avanza la marca aunque la fila ya estuviera inactiva.
     * Solo la del tipo de la entidad borrada: el borrado del perfil 5 no es el del seccionador 5.
     */
    @Modifying
    @Query(value = """
            update catenary_asset
               set enabled_at_source = false,
                   enabled = false,
                   source_sequence_number = coalesce(:sourceSequenceNumber, source_sequence_number),
                   version = version + 1,
                   updated_at = now()
             where source_service = :sourceService
               and type = cast(:type as catenary_asset_type)
               and source_entity_id = :sourceEntityId
               and (source_sequence_number is null
                    or cast(:sourceSequenceNumber as bigint) is null
                    or cast(:sourceSequenceNumber as bigint) >= source_sequence_number)
            """, nativeQuery = true)
    int deactivateFromMasterData(
            @Param("sourceService") String sourceService,
            @Param("type") String type,
            @Param("sourceEntityId") String sourceEntityId,
            @Param("sourceSequenceNumber") Long sourceSequenceNumber
    );

    /**
     * Un seccionador en un poste esta en el paquete de su perfil, y casi siempre sobre su via:
     * mto-configuration no publica el paquete, y la via solo cuando maniobra otra que la del poste (en
     * un haz de vias cuelga a veces del poste de una y aisla otra), que es entonces la suya
     * ({@code own_track}, V14) y no se pisa. Tras el upsert del seccionador, los toma del perfil con
     * el que cuelga, si ese perfil ya llego; si no, los pone {@link #propagateLocationToDisconnectors}
     * cuando llegue. SQL nativo como el upsert, asi que tampoco deja revision de Envers.
     */
    @Modifying
    @Query(value = """
            update catenary_asset disconnector
               set track_id = case when disconnector.own_track then disconnector.track_id else profile.track_id end,
                   execution_package_id = profile.execution_package_id,
                   version = disconnector.version + 1,
                   updated_at = now()
              from catenary_asset profile
             where disconnector.source_service = :sourceService
               and disconnector.source_entity_id = :sourceEntityId
               and disconnector.type = 'DISCONNECTOR'
               and profile.source_service = disconnector.source_service
               and profile.source_entity_id = disconnector.profile_source_id
               and profile.type = 'PROFILE'
               and ((not disconnector.own_track and disconnector.track_id is distinct from profile.track_id)
                    or disconnector.execution_package_id is distinct from profile.execution_package_id)
            """, nativeQuery = true)
    int inheritLocationOfDisconnector(@Param("sourceService") String sourceService, @Param("sourceEntityId") String sourceEntityId);

    /**
     * Un aislador de seccion y un seccionador sin poste estan en el paquete de su via, que
     * mto-configuration no publica para ellos (la via si: la del aislador siempre, la del seccionador
     * sin poste desde su V26). Todos los perfiles de una via traen el mismo (el de la via): se toma el
     * del ultimo que llego. Sin perfiles de su via aun, lo pone {@link #propagatePackageToAssetsOnTrack}.
     * Un seccionador en un poste no entra: lo suyo es {@link #inheritLocationOfDisconnector}.
     *
     * <p>{@code type} es el del activo que acaba de llegar ({@code SECTION_INSULATOR} o
     * {@code DISCONNECTOR}): con el id solo, el aislador 5 tocaria tambien al seccionador 5.</p>
     */
    @Modifying
    @Query(value = """
            update catenary_asset asset
               set execution_package_id = (
                       select profile.execution_package_id
                         from catenary_asset profile
                        where profile.source_service = asset.source_service
                          and profile.type = 'PROFILE'
                          and profile.track_id = asset.track_id
                          and profile.execution_package_id is not null
                        order by profile.updated_at desc, profile.id
                        limit 1),
                   version = asset.version + 1,
                   updated_at = now()
             where asset.source_service = :sourceService
               and asset.source_entity_id = :sourceEntityId
               and asset.type = cast(:type as catenary_asset_type)
               and asset.type in ('SECTION_INSULATOR', 'DISCONNECTOR')
               and asset.profile_source_id is null
               and asset.track_id is not null
            """, nativeQuery = true)
    int inheritPackageOfTrack(@Param("sourceService") String sourceService, @Param("type") String type,
                              @Param("sourceEntityId") String sourceEntityId);

    /**
     * Tras el upsert de un perfil, sus seccionadores le siguen: da igual que evento llegue antes, y un
     * perfil que cambia de via se lleva al seccionador con el. Al que maniobra otra via que la del
     * poste ({@code own_track}) solo le pasa el paquete: su via es la suya.
     */
    @Modifying
    @Query(value = """
            update catenary_asset disconnector
               set track_id = case when disconnector.own_track then disconnector.track_id else profile.track_id end,
                   execution_package_id = profile.execution_package_id,
                   version = disconnector.version + 1,
                   updated_at = now()
              from catenary_asset profile
             where profile.source_service = :sourceService
               and profile.source_entity_id = :profileSourceEntityId
               and profile.type = 'PROFILE'
               and disconnector.source_service = profile.source_service
               and disconnector.profile_source_id = profile.source_entity_id
               and disconnector.type = 'DISCONNECTOR'
               and ((not disconnector.own_track and disconnector.track_id is distinct from profile.track_id)
                    or disconnector.execution_package_id is distinct from profile.execution_package_id)
            """, nativeQuery = true)
    int propagateLocationToDisconnectors(@Param("sourceService") String sourceService,
                                         @Param("profileSourceEntityId") String profileSourceEntityId);

    /**
     * Tras el upsert de un perfil, los aisladores y los seccionadores sin poste de su via toman su
     * paquete: cambia con el de la via.
     */
    @Modifying
    @Query(value = """
            update catenary_asset asset
               set execution_package_id = profile.execution_package_id,
                   version = asset.version + 1,
                   updated_at = now()
              from catenary_asset profile
             where profile.source_service = :sourceService
               and profile.source_entity_id = :profileSourceEntityId
               and profile.type = 'PROFILE'
               and profile.execution_package_id is not null
               and asset.source_service = profile.source_service
               and asset.track_id = profile.track_id
               and asset.type in ('SECTION_INSULATOR', 'DISCONNECTOR')
               and asset.profile_source_id is null
               and asset.execution_package_id is distinct from profile.execution_package_id
            """, nativeQuery = true)
    int propagatePackageToAssetsOnTrack(@Param("sourceService") String sourceService,
                                        @Param("profileSourceEntityId") String profileSourceEntityId);

    /**
     * Una via borrada en origen deja sin sentido todo lo que hay sobre ella. En lo sincronizado es el
     * origen quien lo dice ({@code enabled_at_source}), y la marca avanza hasta el borrado: la
     * secuencia es global en mto-configuration, asi que un evento de un perfil anterior al borrado que
     * llegue despues se descarta en lugar de reactivarlo. Un tramo propio no tiene origen: queda
     * desactivado aqui, y una persona puede reactivarlo.
     *
     * <p>Lo que hay sobre ella es lo que tiene su {@code track_id} y, ademas, el seccionador que
     * cuelga de uno de sus postes y maniobra otra via ({@code own_track}, V14): su {@code track_id}
     * es la otra, pero sin la via de su poste tampoco queda poste del que colgar.</p>
     */
    @Modifying
    @Query(value = """
            update catenary_asset
               set enabled_at_source = case when source_service is null then null else false end,
                   disabled_locally = disabled_locally or source_service is null,
                   enabled = false,
                   source_sequence_number = case when source_service is null then source_sequence_number
                                                 else greatest(source_sequence_number, cast(:sequenceNumber as bigint)) end,
                   version = version + 1,
                   updated_at = now()
             where (track_id = :trackId
                    or (own_track and profile_source_id in (
                            select pole.source_entity_id
                              from catenary_asset pole
                             where pole.type = 'PROFILE'
                               and pole.source_service = catenary_asset.source_service
                               and pole.track_id = :trackId)))
               and (source_service is null
                    or source_sequence_number is null
                    or cast(:sequenceNumber as bigint) is null
                    or cast(:sequenceNumber as bigint) >= source_sequence_number)
            """, nativeQuery = true)
    int deactivateByTrack(@Param("trackId") Long trackId, @Param("sequenceNumber") Long sequenceNumber);
}
