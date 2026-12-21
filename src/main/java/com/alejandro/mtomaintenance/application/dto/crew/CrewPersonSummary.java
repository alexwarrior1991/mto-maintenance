package com.alejandro.mtomaintenance.application.dto.crew;

import java.util.UUID;

/**
 * Una persona de mto-resources dentro de un equipo o de un turno: el jefe, el supervisor, un lineman.
 *
 * <p>Ejemplo:</p>
 * <pre>{@code
 * {"id": "…", "code": "PER-000003", "fullName": "Yossi Cohen", "username": "equipo.jefe", "category": "TEAM_LEADER",
 *  "userId": "6f1b1c8e-…", "userEnabled": true}
 * }</pre>
 *
 * <p>{@code userId} es el id de su usuario de Keycloak y {@code userEnabled} si puede entrar, como los
 * publica mto-resources; {@code null} si no tiene usuario o aun no se sabe.</p>
 */
public record CrewPersonSummary(UUID id, String code, String fullName, String username, String category, String userId,
                                Boolean userEnabled) {
}
