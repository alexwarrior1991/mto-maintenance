package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.export.ReportDocument;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.Appendix;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.Column;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.FigureRow;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.FigureSlot;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.Table;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Bars;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Donut;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Orientation;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Series;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Slice;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Tile;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Tiles;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.TrackRibbons;
import com.alejandro.mtomaintenance.application.dto.export.ReportTone;
import com.alejandro.mtomaintenance.application.dto.export.ReportValue;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByAge;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByMonth;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsBySeverity;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByTrack;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressByType;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressGroup;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapTrack;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * El panel impreso: las mismas cifras y graficas que la pantalla, las vias de un vistazo y, detras, las tablas con todo.
 * En el .xlsx cada grafica es de Excel sobre sus datos, y las tablas van en su hoja.
 */
final class DashboardReportLayout {

    private static final String REPORT = "maintenance-dashboard";
    private static final String SHEET = "Dashboard";

    /** Lo que cabe en una grafica de barras sin que las filas se peguen; la tabla las trae todas. */
    private static final int MAX_BARS = 12;

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH);

    private static final int WIDE = 5;
    private static final int NARROW = 3;

    private final MaintenanceDashboardResponse dashboard;
    private final MaintenanceMapResponse map;
    private final ReportTime time;

    private DashboardReportLayout(MaintenanceDashboardResponse dashboard, MaintenanceMapResponse map, ReportTime time) {
        this.dashboard = dashboard;
        this.map = map;
        this.time = time;
    }

    /** @param map el mapa del mismo ambito y el mismo periodo, sin filtros: de el salen las vias y la lista de defectos */
    static ReportDocument of(MaintenanceDashboardResponse dashboard, MaintenanceMapResponse map, ReportTime time) {
        return new DashboardReportLayout(dashboard, map, time).document();
    }

    private ReportDocument document() {
        String executionPackage = dashboard.executionPackageId() == null ? null
                : ReportLabels.executionPackage(dashboard.executionPackageId(), dashboard.executionPackageName());
        String track = dashboard.trackId() == null ? null : ReportLabels.track(dashboard.trackId(), dashboard.trackName());
        return new ReportDocument(
                ReportLayouts.fileBaseName(REPORT, ReportLayouts.text(dashboard.from()), ReportLayouts.text(dashboard.to()), executionPackage, track),
                SHEET, "Maintenance dashboard",
                ReportLayouts.subtitle(executionPackage == null && track == null ? "All packages" : executionPackage, track,
                        ReportLayouts.period(dashboard.from(), dashboard.to())),
                ReportDocument.Layout.LANDSCAPE, time.generated(), List.of(), null, List.of(), appendices(), figures());
    }

    // ------------------------------------------------------------------------------------ figuras

    private List<FigureRow> figures() {
        List<FigureRow> rows = new ArrayList<>(List.of(
                FigureRow.of(tiles()),
                new FigureRow(List.of(new FigureSlot(progressOfTheScope(), WIDE), new FigureSlot(progressByType(), NARROW),
                        new FigureSlot(assetsByState(), NARROW))),
                new FigureRow(List.of(new FigureSlot(defectsByMonth(), WIDE), new FigureSlot(openBySeverity(), NARROW),
                        new FigureSlot(openAndResolvedBySeverity(), NARROW))),
                new FigureRow(List.of(new FigureSlot(openByTrack(), WIDE), new FigureSlot(openByAge(), NARROW)))));
        List<MapTrack> withPoles = map.tracks().stream().filter(track -> !track.poles().isEmpty()).toList();
        if (!withPoles.isEmpty()) {
            rows.add(FigureRow.of(new TrackRibbons("Tracks at a glance", withPoles.stream().map(TrackFigures::ribbon).toList())));
        }
        return rows;
    }

    private Tiles tiles() {
        ProgressFigures progress = dashboard.progress();
        DefectFigures defects = dashboard.defects();
        long critical = dashboard.bySeverity().getFirst().open();
        return new Tiles("Summary", List.of(
                new Tile("Progress", ReportLayouts.percent(progress.ratio()), progress.checked() + " of " + progress.total() + " assets checked"),
                new Tile("Km checked", oneDecimal(progress.coveredKm()), "of " + oneDecimal(progress.totalKm()) + " km"),
                new Tile("Open defects", String.valueOf(defects.open()), defects.openAtStart() + " at the start of the period"),
                new Tile("Open critical defects", String.valueOf(critical),
                        defects.oldestCritical() == null ? "none" : "oldest: " + defects.oldestCritical().days() + " days"),
                new Tile("Defects resolved", ReportLayouts.percent(defects.resolvedRatio()),
                        defects.resolved() + " of " + (defects.resolved() + defects.open()) + " in the period"),
                new Tile("Time to resolve", days(defects.averageResolutionDays()), "critical: " + days(defects.averageCriticalResolutionDays()))));
    }

    /** Por paquete si hay varios; si no, por via. */
    private Bars progressOfTheScope() {
        boolean byPackage = dashboard.byPackage().size() > 1;
        List<ProgressGroup> groups = byPackage ? dashboard.byPackage() : dashboard.byTrack();
        List<ProgressGroup> shown = groups.stream().limit(MAX_BARS).toList();
        String title = "Progress by " + (byPackage ? "package" : "track")
                + (shown.size() < groups.size() ? " (first " + shown.size() + " of " + groups.size() + ")" : "");
        return progressBars(title, shown.stream().map(byPackage ? DashboardReportLayout::packageOf : DashboardReportLayout::trackOf).toList(),
                shown.stream().map(ProgressGroup::progress).toList());
    }

    private Bars progressByType() {
        return progressBars("Progress by asset type", dashboard.byType().stream().map(row -> ReportLabels.of(row.assetType())).toList(),
                dashboard.byType().stream().map(ProgressByType::progress).toList());
    }

    private static Bars progressBars(String title, List<String> names, List<ProgressFigures> rows) {
        return new Bars(title, Orientation.HORIZONTAL, true, names, List.of(
                series(ReportLabels.of(AssetCheckState.CHECKED), ReportTone.CHECKED, rows, ProgressFigures::checked),
                series(ReportLabels.of(AssetCheckState.IN_PROGRESS), ReportTone.IN_PROGRESS, rows, ProgressFigures::inProgress),
                series(ReportLabels.of(AssetCheckState.PENDING), ReportTone.PENDING, rows, ProgressFigures::pending)),
                rows.stream().map(row -> ReportLayouts.percent(row.ratio())).toList());
    }

    private Donut assetsByState() {
        ProgressFigures progress = dashboard.progress();
        return new Donut("Assets by state", ReportLayouts.percent(progress.ratio()), "checked", List.of(
                new Slice(ReportLabels.of(AssetCheckState.CHECKED), progress.checked(), ReportTone.CHECKED),
                new Slice(ReportLabels.of(AssetCheckState.IN_PROGRESS), progress.inProgress(), ReportTone.IN_PROGRESS),
                new Slice(ReportLabels.of(AssetCheckState.PENDING), progress.pending(), ReportTone.PENDING)));
    }

    private Donut openBySeverity() {
        return new Donut("Open defects by severity", String.valueOf(dashboard.defects().open()), "open", dashboard.bySeverity().stream()
                .map(row -> new Slice(ReportLabels.of(row.severity()), row.open(), ReportLabels.toneOf(row.severity()))).toList());
    }

    private Bars defectsByMonth() {
        List<DefectsByMonth> months = dashboard.byMonth();
        return new Bars("Defects detected and resolved by month", Orientation.VERTICAL, false,
                months.stream().map(row -> MONTH.format(row.month())).toList(), List.of(
                series("Detected", ReportTone.DETECTED, months, DefectsByMonth::detected),
                series("Resolved", ReportTone.RESOLVED, months, DefectsByMonth::resolved)), List.of());
    }

    private Bars openAndResolvedBySeverity() {
        List<DefectsBySeverity> severities = dashboard.bySeverity();
        return new Bars("Open and resolved by severity", Orientation.HORIZONTAL, true,
                severities.stream().map(row -> ReportLabels.of(row.severity())).toList(), List.of(
                series("Resolved", ReportTone.RESOLVED, severities, DefectsBySeverity::resolved),
                new Series("Open", ReportTone.DETECTED, severities.stream().map(DefectsBySeverity::open).toList())), List.of());
    }

    private Bars openByAge() {
        List<DefectsByAge> ages = dashboard.byAge();
        return new Bars("Age of the open defects", Orientation.HORIZONTAL, true, ages.stream().map(row -> ReportLabels.of(row.age())).toList(),
                List.of(new Series("Open", ages.stream().map(row -> ReportLabels.toneOf(row.age())).toList(), ages.stream().map(DefectsByAge::open).toList())),
                List.of());
    }

    private Bars openByTrack() {
        List<DefectsByTrack> tracks = dashboard.openTracks().stream().limit(MAX_BARS).toList();
        return new Bars("Tracks with most open defects", Orientation.HORIZONTAL, true, tracks.stream().map(DashboardReportLayout::trackOf).toList(), List.of(
                series("Critical", ReportTone.CRITICAL, tracks, DefectsByTrack::critical),
                series("High", ReportTone.HIGH, tracks, DefectsByTrack::high),
                series("Medium", ReportTone.MEDIUM, tracks, DefectsByTrack::medium),
                series("Low", ReportTone.LOW, tracks, DefectsByTrack::low)), List.of());
    }

    private static <T> Series series(String name, ReportTone tone, List<T> rows, ToLongFunction<T> value) {
        return new Series(name, tone, rows.stream().map(value::applyAsLong).toList());
    }

    // ------------------------------------------------------------------------------------- tablas

    /** En papel, lo que las graficas no dicen con sus cifras: el avance de cada via y cada defecto. Lo demas, en el .xlsx. */
    private List<Appendix> appendices() {
        return List.of(
                new Appendix("Progress by package", progressTable("Package", dashboard.byPackage(), DashboardReportLayout::packageOf, ProgressGroup::progress),
                        dashboard.byPackage().size() > 1),
                new Appendix("Progress by track", progressTable("Track", dashboard.byTrack(), DashboardReportLayout::trackOf, ProgressGroup::progress)),
                new Appendix("Progress by asset type", progressTable("Asset type", dashboard.byType(), row -> ReportLabels.of(row.assetType()),
                        ProgressByType::progress), false),
                new Appendix("Defects by severity", new Table(columns("Severity", "Detected", "Resolved", "Open", "In repair"),
                        dashboard.bySeverity().stream().map(row -> counts(ReportLabels.of(row.severity()), row.detected(), row.resolved(), row.open(),
                                row.beingRepaired())).toList()), false),
                new Appendix("Defects by month", new Table(columns("Month", "Detected", "Resolved", "Open at month end"),
                        dashboard.byMonth().stream().map(row -> counts(row.month().toString(), row.detected(), row.resolved(), row.open())).toList()), false),
                new Appendix("Open defects by age", new Table(columns("Age", "Open"),
                        dashboard.byAge().stream().map(row -> counts(ReportLabels.of(row.age()), row.open())).toList()), false),
                new Appendix("Open defects by track", new Table(columns("Track", "Open", "Critical", "High", "Medium", "Low"),
                        dashboard.openTracks().stream().map(row -> counts(trackOf(row), row.open(), row.critical(), row.high(), row.medium(), row.low()))
                                .toList()), false),
                new Appendix("Defects", TrackFigures.defectTable(map.tracks(), time)));
    }

    private static <T> Table progressTable(String first, List<T> rows, Function<T, String> name, Function<T, ProgressFigures> progress) {
        return new Table(columns(first, "Assets", "Checked", "In progress", "Pending", "Completion", "Km checked", "Km total"),
                rows.stream().map(row -> progressRow(name.apply(row), progress.apply(row))).toList());
    }

    private static List<ReportValue> progressRow(String name, ProgressFigures figures) {
        return List.of(ReportValue.text(name), ReportValue.count(figures.total()), ReportValue.count(figures.checked()),
                ReportValue.count(figures.inProgress()), ReportValue.count(figures.pending()), ReportValue.ratio(figures.ratio()),
                ReportValue.decimal(figures.coveredKm(), 3), ReportValue.decimal(figures.totalKm(), 3));
    }

    private static List<ReportValue> counts(String name, long... values) {
        List<ReportValue> row = new ArrayList<>(List.of(ReportValue.text(name)));
        for (long value : values) {
            row.add(ReportValue.count(value));
        }
        return row;
    }

    /** La primera es la que nombra, y la ancha. */
    private static List<Column> columns(String first, String... others) {
        List<Column> columns = new ArrayList<>(List.of(new Column(first, 14)));
        for (String other : others) {
            columns.add(new Column(other, 7));
        }
        return columns;
    }

    // ------------------------------------------------------------------------------------- textos

    private static String packageOf(ProgressGroup group) {
        return ReportLabels.executionPackage(group.executionPackageId(), group.executionPackageName());
    }

    private static String trackOf(ProgressGroup group) {
        return ReportLayouts.subtitle(packageOf(group), ReportLabels.track(group.trackId(), group.trackName()));
    }

    private static String trackOf(DefectsByTrack row) {
        return ReportLayouts.subtitle(ReportLabels.executionPackage(row.executionPackageId(), row.executionPackageName()),
                ReportLabels.track(row.trackId(), row.trackName()));
    }

    private static String oneDecimal(BigDecimal value) {
        return ReportLayouts.decimal(value, 1);
    }

    private static String days(BigDecimal days) {
        return days == null ? "-" : ReportLayouts.decimal(days, 1) + " days";
    }
}
