package com.alejandro.mtomaintenance.infrastructure.persistence.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Los nombres de los paquetes, las vias y las estaciones de mto-configuration (V31): una foto de solo
 * lectura que escriben sus tres eventos y leen el panel, el mapa y sus informes impresos. Todo SQL nativo,
 * sin entidad: nadie la modifica por la API y no se audita.
 */
@Repository
public class InfrastructureNameRepository {

    /** Que se nombra. El id solo no basta: el paquete 5, la via 5 y la estacion 5 existen a la vez. */
    public enum Kind {
        EXECUTION_PACKAGE,
        TRACK,
        STATION
    }

    /** Un nombre leido. {@code fullName} solo lo tiene una estacion; el paquete, una via y una estacion. */
    public record InfrastructureName(Long id, String name, String fullName, Long executionPackageId) {
    }

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * La marca de agua se compara dentro del {@code WHERE}, como en las demas fotos: un evento mas antiguo que lo
     * aplicado no toca la fila (devuelve 0). Uno sin numero de secuencia se aplica y conserva la marca.
     */
    public int upsert(Kind kind, Long sourceId, String name, String fullName, Long executionPackageId, Long sequenceNumber) {
        return entityManager.createNativeQuery("""
                insert into infrastructure_name (kind, source_id, name, full_name, execution_package_id, source_sequence_number, updated_at)
                values (:kind, :sourceId, :name, cast(:fullName as varchar), cast(:executionPackageId as bigint),
                        cast(:sequenceNumber as bigint), now())
                on conflict (kind, source_id) do update
                   set name = excluded.name,
                       full_name = excluded.full_name,
                       execution_package_id = excluded.execution_package_id,
                       source_sequence_number = coalesce(excluded.source_sequence_number, infrastructure_name.source_sequence_number),
                       updated_at = now()
                 where infrastructure_name.source_sequence_number is null
                    or excluded.source_sequence_number is null
                    or excluded.source_sequence_number >= infrastructure_name.source_sequence_number
                """)
                .setParameter("kind", kind.name())
                .setParameter("sourceId", sourceId)
                .setParameter("name", name)
                .setParameter("fullName", fullName)
                .setParameter("executionPackageId", executionPackageId)
                .setParameter("sequenceNumber", sequenceNumber)
                .executeUpdate();
    }

    /** Todos los de una clase, por su id: son unos cientos en toda la obra. */
    public Map<Long, InfrastructureName> findAll(Kind kind) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                select source_id, name, full_name, execution_package_id from infrastructure_name where kind = :kind
                """)
                .setParameter("kind", kind.name())
                .getResultList();
        Map<Long, InfrastructureName> names = new HashMap<>();
        for (Object[] row : rows) {
            Long id = ((Number) row[0]).longValue();
            names.put(id, new InfrastructureName(id, (String) row[1], (String) row[2], row[3] == null ? null : ((Number) row[3]).longValue()));
        }
        return names;
    }
}
