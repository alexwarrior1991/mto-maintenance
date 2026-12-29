package com.alejandro.mtomaintenance.domain.model;



/** Como va la revision de un activo en un periodo: es lo que pinta el panel y el mapa. */
public enum AssetCheckState {

    /** Revisado dentro del periodo: una tarea completada o una inspeccion. */
    CHECKED,

    /** Sin revisar todavia, con una tarea abierta en una orden planificada o en marcha. */
    IN_PROGRESS,

    /** Sin revisar en el periodo y sin trabajo previsto. */
    PENDING
}
