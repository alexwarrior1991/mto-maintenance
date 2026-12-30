package com.alejandro.mtomaintenance.infrastructure.web.controller;

import com.alejandro.mtomaintenance.application.dto.common.PageResponse;
import com.alejandro.mtomaintenance.application.dto.export.ExportedReport;
import com.alejandro.mtomaintenance.application.dto.export.ReportFormat;
import com.alejandro.mtomaintenance.application.dto.export.ReportMediaTypes;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter.DefectSituation;
import com.alejandro.mtomaintenance.application.dto.report.ProgressReportResponse;
import com.alejandro.mtomaintenance.application.dto.shift.MaintenanceShiftResponse;
import com.alejandro.mtomaintenance.application.dto.shift.ShiftReportResponse;
import com.alejandro.mtomaintenance.application.service.MaintenanceOverviewService;
import com.alejandro.mtomaintenance.application.service.MaintenanceReportService;
import com.alejandro.mtomaintenance.application.service.MaintenanceShiftService;
import com.alejandro.mtomaintenance.application.service.MaintenanceTaskService;
import com.alejandro.mtomaintenance.application.service.ReportExportService;
import com.alejandro.mtomaintenance.configuration.security.RestAccessDeniedHandler;
import com.alejandro.mtomaintenance.configuration.security.RestAuthenticationEntryPoint;
import com.alejandro.mtomaintenance.configuration.security.SecurityAuthorityPrefixes;
import com.alejandro.mtomaintenance.configuration.security.SecurityConfiguration;
import com.alejandro.mtomaintenance.configuration.security.SecurityRoles;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.PossessionType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.ShiftStatus;
import com.alejandro.mtomaintenance.infrastructure.web.exception.GlobalExceptionHandler;
import com.alejandro.mtomaintenance.support.OverviewSamples;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El contrato HTTP de la descarga, con la cadena de seguridad real: que cada formato salga con su
 * tipo de contenido y su nombre de fichero, que sin parametro siga saliendo el JSON de siempre y que
 * un formato desconocido sea un 400 y no un 500.
 *
 * <p>Va en su propia clase y no en {@code MaintenanceOrderControllerMockMvcTest} porque un
 * {@code @WebMvcTest} solo levanta los controladores que se le nombran: el de ordenes no puede
 * alojar pruebas de estos dos. Es la misma razon por la que aquella clase existe aparte.</p>
 *
 * <p>Tambien es la comprobacion de que la exportacion no toca la seguridad: las rutas no cambian,
 * {@code ?format} es un parametro, y {@code SecurityConfiguration} decide por ruta y verbo. Que un
 * token con {@code MAINTENANCE_READ} se lleve el .xlsx se verifica aqui en vez de suponerlo.</p>
 *
 * <p>Por la misma razon aloja lo que solo se ve por HTTP en la busqueda de turnos: el
 * {@code trackId} repetido.</p>
 */
@WebMvcTest({MaintenanceReportController.class, MaintenanceOverviewController.class, MaintenanceShiftController.class})
@Import({SecurityConfiguration.class, RestAuthenticationEntryPoint.class, RestAccessDeniedHandler.class, GlobalExceptionHandler.class})
class ReportExportControllerMockMvcTest {

    private static final String PROGRESS = "/api/v1/maintenance/reports/progress";
    private static final String MONTHLY = "/api/v1/maintenance/reports/monthly";
    private static final String DASHBOARD = "/api/v1/maintenance/reports/dashboard";
    private static final String MAP = "/api/v1/maintenance/reports/map";
    private static final String SHIFTS = "/api/v1/maintenance/shifts";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private MaintenanceReportService reportService;

    @MockitoBean
    private MaintenanceOverviewService overviewService;

    @MockitoBean
    private MaintenanceShiftService shiftService;

    @MockitoBean
    private MaintenanceTaskService taskService;

    @MockitoBean
    private ReportExportService reportExports;

    @Test
    void eachFormatIsServedAsItsOwnFileWithTheNameTheLayoutChose() throws Exception {
        UUID shiftId = UUID.randomUUID();
        when(reportService.progress(null, null, null, null, null)).thenReturn(progress());
        when(shiftService.report(shiftId)).thenReturn(shiftReport());
        when(reportExports.exportProgressReport(any(), eq(ReportFormat.XLSX))).thenReturn(
                new ExportedReport("progress-report-2026-01-31-ep6.xlsx", ReportMediaTypes.XLSX, bytes("PK-workbook")));
        when(reportExports.exportShiftReport(any(), eq(ReportFormat.PDF))).thenReturn(
                new ExportedReport("shift-report-2026-01-27-SH-000001.pdf", ReportMediaTypes.PDF, bytes("%PDF-1.4")));

        mockMvc.perform(get(PROGRESS).param("format", "xlsx").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", ReportMediaTypes.XLSX))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"progress-report-2026-01-31-ep6.xlsx\""))
                .andExpect(header().string("Content-Length", "11"));

        // En mayusculas para que quede fijado que el enlace funciona lo escriba quien lo escriba.
        mockMvc.perform(get(SHIFTS + "/{id}/report", shiftId).param("format", "PDF").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", ReportMediaTypes.PDF))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"shift-report-2026-01-27-SH-000001.pdf\""))
                .andExpect(content().string("%PDF-1.4"));
    }

    @Test
    void withoutAFormatTheThreeEndpointsAnswerTheJsonTheyAlwaysAnswered() throws Exception {
        UUID shiftId = UUID.randomUUID();
        when(reportService.progress(null, null, null, null, null)).thenReturn(progress());
        when(shiftService.report(shiftId)).thenReturn(shiftReport());

        mockMvc.perform(get(PROGRESS).with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.checkedAssets").value(318))
                .andExpect(header().doesNotExist("Content-Disposition"));

        mockMvc.perform(get(SHIFTS + "/{id}/report", shiftId).param("format", "json").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shift.code").value("SH-000001"))
                .andExpect(jsonPath("$.rows").isArray());

        mockMvc.perform(get(MONTHLY).param("month", "2026-01").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk());

        verifyNoInteractions(reportExports);
    }

    @Test
    void aMonthlyReportWithoutMonthIsA400() throws Exception {
        mockMvc.perform(get(MONTHLY).with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("REQ-400"))
                .andExpect(jsonPath("$.validationErrors[0].field").value("month"));

        verifyNoInteractions(reportService);
    }

    @Test
    void anUnknownFormatIsARejectedRequestAndNothingIsExported() throws Exception {
        when(reportService.progress(null, null, null, null, null)).thenReturn(progress());

        mockMvc.perform(get(PROGRESS).param("format", "csv").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VAL-001"))
                .andExpect(jsonPath("$.message").value(Matchers.containsString("xlsx")));

        verify(reportExports, never()).exportProgressReport(any(), any());
    }

    @Test
    void downloadingIsReadingSoTheReadRoleIsEnoughAndNoTokenIsNotEnough() throws Exception {
        when(reportService.progress(null, null, null, null, null)).thenReturn(progress());
        when(reportExports.exportProgressReport(any(), eq(ReportFormat.XLSX)))
                .thenReturn(new ExportedReport("progress-report.xlsx", ReportMediaTypes.XLSX, bytes("PK")));

        mockMvc.perform(get(PROGRESS).param("format", "xlsx").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk());
        mockMvc.perform(get(PROGRESS).param("format", "xlsx"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("AUTH-401"));
        mockMvc.perform(get(PROGRESS).param("format", "xlsx").with(role(SecurityRoles.OPS_METRICS)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("AUTH-403"));
    }

    @Test
    void theDashboardIsJsonForTheScreenAndAFileWithItsTracksToPrint() throws Exception {
        when(overviewService.dashboard(null, OverviewSamples.TRACK_ID, null, null)).thenReturn(OverviewSamples.dashboard());
        when(overviewService.map(any())).thenReturn(OverviewSamples.map());
        when(reportExports.exportDashboard(any(), any(), eq(ReportFormat.PDF)))
                .thenReturn(new ExportedReport("maintenance-dashboard.pdf", ReportMediaTypes.PDF, bytes("%PDF")));

        mockMvc.perform(get(DASHBOARD).param("trackId", "61").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.ratio").value(0.6))
                .andExpect(jsonPath("$.bySeverity[0].severity").value("CRITICAL"))
                .andExpect(jsonPath("$.byMonth[0].month").value("2026-01"));
        verify(overviewService, never()).map(any());

        mockMvc.perform(get(DASHBOARD).param("trackId", "61").param("format", "pdf").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"maintenance-dashboard.pdf\""));
        // El periodo que calculo el panel, no el que se pidio: las dos mitades del fichero son de los mismos dias.
        verify(overviewService).map(MaintenanceMapFilter.of(null, List.of(OverviewSamples.TRACK_ID), OverviewSamples.FROM, OverviewSamples.TO));
    }

    @Test
    void theMapTakesEveryFilterAndTheListsRepeatTheirParameter() throws Exception {
        when(overviewService.map(any())).thenReturn(OverviewSamples.map());

        mockMvc.perform(get(MAP).param("executionPackageId", "6").param("trackId", "61", "62").param("from", "2026-01-01").param("to", "2026-03-31")
                        .param("stationId", "9").param("assetType", "PROFILE", "DISCONNECTOR").param("state", "PENDING")
                        .param("severity", "HIGH", "CRITICAL").param("defects", "OPEN").param("fromKp", "-77.960").param("toKp", "17500")
                        .with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tracks[0].poles[0].state").value("CHECKED"))
                .andExpect(jsonPath("$.tracks[0].equipment[1].position").value(20.5));

        verify(overviewService).map(new MaintenanceMapFilter(6L, List.of(61L, 62L), OverviewSamples.FROM, OverviewSamples.TO, 9L,
                Set.of(CatenaryAssetType.PROFILE, CatenaryAssetType.DISCONNECTOR), Set.of(AssetCheckState.PENDING),
                Set.of(DefectSeverity.HIGH, DefectSeverity.CRITICAL), DefectSituation.OPEN, new BigDecimal("-77.960"), new BigDecimal("17500")));
    }

    @Test
    void theDashboardAndTheMapAreReadWithTheReadRoleAndAWrongFilterIsA400() throws Exception {
        for (String route : List.of(DASHBOARD, MAP)) {
            mockMvc.perform(get(route)).andExpect(status().isUnauthorized());
            mockMvc.perform(get(route).with(role(SecurityRoles.OPS_METRICS))).andExpect(status().isForbidden());
            mockMvc.perform(get(route).param("format", "csv").with(role(SecurityRoles.MAINTENANCE_READ))).andExpect(status().isBadRequest());
        }
        mockMvc.perform(get(MAP).param("severity", "HUGE").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.validationErrors[0].field").value("severity"));

        verifyNoInteractions(overviewService, reportExports);
    }

    /**
     * Va aqui porque es la clase que levanta el controlador de turnos. Un aislador que une dos vias
     * se trabaja desde un turno de cualquiera, y quien completa su tarea pide los de las dos de una
     * vez: el parametro se repite, y un valor solo sigue siendo lo de siempre.
     */
    @Test
    void theShiftsOfSeveralTracksAreAskedForInOneSearchWithTheTrackRepeated() throws Exception {
        when(shiftService.search(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageResponse<>(List.of(), null));

        mockMvc.perform(get(SHIFTS).param("trackId", "12", "13").param("status", "IN_PROGRESS").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk());
        mockMvc.perform(get(SHIFTS).param("trackId", "12").with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk());
        mockMvc.perform(get(SHIFTS).with(role(SecurityRoles.MAINTENANCE_READ)))
                .andExpect(status().isOk());

        verify(shiftService).search(eq(null), eq(null), eq(null), eq(null), eq(List.of(12L, 13L)), eq(null), eq(ShiftStatus.IN_PROGRESS), eq(null), any());
        verify(shiftService).search(eq(null), eq(null), eq(null), eq(null), eq(List.of(12L)), eq(null), eq(null), eq(null), any());
        verify(shiftService).search(eq(null), eq(null), eq(null), eq(null), eq(null), eq(null), eq(null), eq(null), any());
    }

    private static byte[] bytes(String content) {
        return content.getBytes(StandardCharsets.US_ASCII);
    }

    private static RequestPostProcessor role(String... roles) {
        String[] authorities = new String[roles.length];
        for (int index = 0; index < roles.length; index++) {
            authorities[index] = SecurityAuthorityPrefixes.ROLE_PREFIX + roles[index];
        }
        return jwt().authorities(AuthorityUtils.createAuthorityList(authorities));
    }

    private static ProgressReportResponse progress() {
        return new ProgressReportResponse(null, null, 412, 318, new BigDecimal("0.7718"),
                new BigDecimal("17.240"), new BigDecimal("22.340"), List.of());
    }

    private static ShiftReportResponse shiftReport() {
        MaintenanceShiftResponse shift = new MaintenanceShiftResponse(UUID.randomUUID(), "SH-000001", LocalDate.of(2026, 1, 27),
                null, "Rishpon", null, PossessionType.PARTIAL, null, null, null, null, null, null,
                List.of(), null, null, 6L, List.of(2L), null, null, null, null, null, List.of(), List.of(), List.of(), null, ShiftStatus.PLANNED,
                null, null, null);
        return new ShiftReportResponse(shift, 0, 0, 0, 0, 0, List.of(), 0, List.of());
    }
}
