package com.alejandro.mtomaintenance.infrastructure.web.controller;

import com.alejandro.mtomaintenance.application.dto.export.ReportFormat;
import com.alejandro.mtomaintenance.application.dto.export.ReportMediaTypes;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter.DefectSituation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse;
import com.alejandro.mtomaintenance.application.service.MaintenanceOverviewService;
import com.alejandro.mtomaintenance.application.service.ReportExportService;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** El panel y el mapa de mantenimiento, para la pantalla (JSON) y para imprimir (.xlsx y .pdf). */
@RestController
@RequestMapping(MaintenanceApiPaths.BASE + "/reports")
@Tag(name = "Reports")
@RequiredArgsConstructor
public class MaintenanceOverviewController {

    private static final String FROM = "First day of the period; without it, 1 January of the year of its end";
    private static final String TO = "Last day of the period, included; without it, today";

    private final MaintenanceOverviewService overviewService;
    private final ReportExportService reportExports;

    @Operation(summary = "Dashboard", description = "Progress by package, track and asset type, and the defects of the period by severity, month, age and track.")
    @ApiResponse(responseCode = "200", description = "The dashboard as JSON, as a workbook with charts or as a printable PDF", content = {
            @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = MaintenanceDashboardResponse.class)),
            @Content(mediaType = ReportMediaTypes.XLSX, schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = ReportMediaTypes.PDF, schema = @Schema(type = "string", format = "binary"))})
    @GetMapping("/dashboard")
    public ResponseEntity<?> dashboard(
            @RequestParam(required = false) Long executionPackageId,
            @RequestParam(required = false) Long trackId,
            @Parameter(description = FROM) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = TO) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = ReportDownloads.FORMAT) @RequestParam(required = false) String format) {
        ReportFormat requested = ReportFormat.of(format);
        MaintenanceDashboardResponse dashboard = overviewService.dashboard(executionPackageId, trackId, from, to);
        if (requested.isJson()) {
            return ResponseEntity.ok(dashboard);
        }
        // El fichero lleva ademas las vias y la lista de defectos, que son del mapa del mismo ambito.
        MaintenanceMapResponse map = overviewService.map(
                MaintenanceMapFilter.of(executionPackageId, trackId == null ? List.of() : List.of(trackId), dashboard.from(), dashboard.to()));
        return ReportDownloads.of(reportExports.exportDashboard(dashboard, map, requested));
    }

    @Operation(summary = "Map", description = "Each track with its poles, disconnectors and section insulators, their check state and their defects. "
            + "The filters do not remove anything: they say what matches, so the track is still drawn whole.")
    @ApiResponse(responseCode = "200", description = "The map as JSON, as a workbook or as a printable PDF", content = {
            @Content(mediaType = MediaType.APPLICATION_JSON_VALUE, schema = @Schema(implementation = MaintenanceMapResponse.class)),
            @Content(mediaType = ReportMediaTypes.XLSX, schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = ReportMediaTypes.PDF, schema = @Schema(type = "string", format = "binary"))})
    @GetMapping("/map")
    public ResponseEntity<?> map(
            @RequestParam(required = false) Long executionPackageId,
            @Parameter(description = "One or several tracks, repeating the parameter") @RequestParam(required = false) List<Long> trackId,
            @Parameter(description = FROM) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = TO) @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Long stationId,
            @RequestParam(required = false) Set<CatenaryAssetType> assetType,
            @RequestParam(required = false) Set<AssetCheckState> state,
            @RequestParam(required = false) Set<DefectSeverity> severity,
            @Parameter(description = "Only what has a defect: open, resolved in the period, or any of them") @RequestParam(required = false) DefectSituation defects,
            @RequestParam(required = false) BigDecimal fromKp,
            @RequestParam(required = false) BigDecimal toKp,
            @Parameter(description = ReportDownloads.FORMAT) @RequestParam(required = false) String format) {
        ReportFormat requested = ReportFormat.of(format);
        MaintenanceMapFilter filter = new MaintenanceMapFilter(executionPackageId, trackId, from, to, stationId, assetType, state, severity, defects,
                fromKp, toKp);
        MaintenanceMapResponse map = overviewService.map(filter);
        if (requested.isJson()) {
            return ResponseEntity.ok(map);
        }
        return ReportDownloads.of(reportExports.exportMap(map, filter, requested));
    }
}
