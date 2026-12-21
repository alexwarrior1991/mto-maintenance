package com.alejandro.mtomaintenance.application.exception;

/**
 * Los equipos son de mto-resources (Recursos > Organigrama): se componen alli de personas y de vehiculos
 * y llegan por evento. Aqui ni se crean ni se editan, y uno local de antes (o uno desactivado) no recibe
 * ordenes ni turnos nuevos. Responde 409 {@code TEA-001}.
 */
public class TeamOfResourcesException extends BusinessException {

    public TeamOfResourcesException(String message) {
        super(message);
    }
}
