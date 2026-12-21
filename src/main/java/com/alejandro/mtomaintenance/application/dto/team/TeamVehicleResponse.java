package com.alejandro.mtomaintenance.application.dto.team;

import java.util.UUID;

/**
 * Un vehiculo de un equipo, de mto-resources: su id alli, su codigo (el de la flota si ya llego, si no
 * el que trajo el evento del equipo) y si es el principal, que es el {@code defaultVehicleId} del equipo.
 *
 * <p>Ejemplo, dentro de {@code MaintenanceTeamResponse.vehicles}:</p>
 * <pre>{@code
 * {"id": "f0000000-0000-4000-8000-000000000007", "code": "RR-07", "main": true}
 * }</pre>
 */
public record TeamVehicleResponse(UUID id, String code, boolean main) {
}
