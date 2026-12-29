package com.alejandro.mtomaintenance.application.service;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse;

import java.time.LocalDate;

/**
 * El panel y el mapa de mantenimiento: la misma lectura (que se reviso en un periodo y que defectos hubo en el)
 * contada de dos maneras. Salen de las mismas reglas, asi que un numero del panel es el de lo que pinta el mapa.
 */
public interface MaintenanceOverviewService {

    /**
     * @param executionPackageId y {@code trackId} acotan; sin ninguno, toda la obra
     * @param from y {@code to}, los dos incluidos; sin fin, hoy, y sin principio, desde el 1 de enero
     */
    MaintenanceDashboardResponse dashboard(Long executionPackageId, Long trackId, LocalDate from, LocalDate to);

    MaintenanceMapResponse map(MaintenanceMapFilter filter);
}
