package com.alejandro.mtomaintenance.support;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByAge;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByMonth;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsBySeverity;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByTrack;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.OldestDefect;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressByType;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.ProgressGroup;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapDefect;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapEquipment;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapPole;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapStation;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapTrack;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.domain.model.DefectAge;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

/** Un panel y un mapa ya calculados, para probar lo que viene despues: la disposicion, los ficheros y las rutas. */
public final class OverviewSamples {

    public static final LocalDate FROM = LocalDate.of(2026, 1, 1);
    public static final LocalDate TO = LocalDate.of(2026, 3, 31);
    public static final long PACKAGE_ID = 6;
    public static final long TRACK_ID = 61;

    private static final Instant NOW = Instant.parse("2026-03-31T18:00:00Z");
    private static final int POLES = 40;
    private static final BigDecimal FIRST_KP = new BigDecimal("17500");

    private OverviewSamples() {
    }

    /** Dos paquetes, tres vias y seis defectos: uno de ellos, critico y abierto hace 40 dias. */
    public static MaintenanceDashboardResponse dashboard() {
        return new MaintenanceDashboardResponse(NOW, FROM, TO, null, null, null, null, progress(100, 60, 10),
                List.of(group("EP6", null, progress(70, 50, 5)), group("EP8", null, progress(30, 10, 5))),
                List.of(group("EP6", "TRACK 1", progress(40, 30, 3)), group("EP6", "TRACK 2", progress(30, 20, 2)), group("EP8", "TRACK 1", progress(30, 10, 5))),
                List.of(new ProgressByType(CatenaryAssetType.PROFILE, progress(90, 56, 8)), new ProgressByType(CatenaryAssetType.DISCONNECTOR, progress(10, 4, 2))),
                new DefectFigures(1, 5, 2, 4, 1, new BigDecimal("0.3333"), new BigDecimal("12.5"), null, new OldestDefect(UUID.randomUUID(), "DEF-000001", 40)),
                List.of(new DefectsBySeverity(DefectSeverity.CRITICAL, 1, 0, 1, 1), new DefectsBySeverity(DefectSeverity.HIGH, 2, 1, 1, 0),
                        new DefectsBySeverity(DefectSeverity.MEDIUM, 1, 1, 1, 0), new DefectsBySeverity(DefectSeverity.LOW, 1, 0, 1, 0)),
                List.of(new DefectsByMonth(YearMonth.of(2026, 1), 2, 0, 3), new DefectsByMonth(YearMonth.of(2026, 2), 2, 1, 4),
                        new DefectsByMonth(YearMonth.of(2026, 3), 1, 1, 4)),
                List.of(new DefectsByAge(DefectAge.UNDER_ONE_WEEK, 1), new DefectsByAge(DefectAge.UNDER_ONE_MONTH, 1),
                        new DefectsByAge(DefectAge.UNDER_THREE_MONTHS, 1), new DefectsByAge(DefectAge.OVER_THREE_MONTHS, 1)),
                List.of(new DefectsByTrack(PACKAGE_ID, "EP6", TRACK_ID, "TRACK 1", 4, 1, 1, 1, 1)));
    }

    /** La TRACK 1 del EP6, con todo dentro de lo que se pide. */
    public static MaintenanceMapResponse map() {
        return map(pole -> true);
    }

    /**
     * Una via de cuarenta postes cada 50 m desde el 17+500, con un seccionador en el decimo, un aislador entre el 20 y el 21,
     * la estacion entre los dos, y tres defectos: el critico y uno resuelto en el decimo, y uno alto en el 30.
     */
    public static MaintenanceMapResponse map(IntPredicate matches) {
        List<MapPole> poles = IntStream.range(0, POLES).mapToObj(index -> pole(index, matches.test(index))).toList();
        List<MapEquipment> equipment = List.of(
                equipment(CatenaryAssetType.DISCONNECTOR, "NS 1", "10", AssetCheckState.PENDING, matches.test(10)),
                equipment(CatenaryAssetType.SECTION_INSULATOR, "W31", "20.5", AssetCheckState.CHECKED, matches.test(20)));
        List<MapDefect> defects = List.of(
                defect("DEF-000001", DefectSeverity.CRITICAL, poles.get(10), 10, null, matches.test(10)),
                defect("DEF-000002", DefectSeverity.HIGH, poles.get(10), 10, LocalDate.of(2026, 3, 1), matches.test(10)),
                defect("DEF-000003", DefectSeverity.HIGH, poles.get(30), 30, null, matches.test(30)));
        MapFigures figures = new MapFigures(42, 21, 1, 20, 2, 1);
        MapTrack track = new MapTrack(TRACK_ID, "TRACK 1", PACKAGE_ID, "EP6", figures, new BigDecimal("0.5000"),
                List.of(new MapStation(9L, "NET", "Netanya", new BigDecimal("10"), new BigDecimal("20.5"))), poles, equipment, defects);
        return new MaintenanceMapResponse(NOW, FROM, TO, figures, figures, List.of(track));
    }

    private static ProgressFigures progress(long total, long checked, long inProgress) {
        return new ProgressFigures(total, checked, inProgress, total - checked - inProgress,
                BigDecimal.valueOf(checked).divide(BigDecimal.valueOf(total), 4, RoundingMode.HALF_UP), new BigDecimal("1.250"), new BigDecimal("2.500"));
    }

    private static ProgressGroup group(String executionPackage, String track, ProgressFigures progress) {
        return new ProgressGroup(PACKAGE_ID, executionPackage, track == null ? null : TRACK_ID, track, progress, 1);
    }

    private static MapPole pole(int index, boolean matches) {
        AssetCheckState state = index < 20 ? AssetCheckState.CHECKED : index == 20 ? AssetCheckState.IN_PROGRESS : AssetCheckState.PENDING;
        return new MapPole(UUID.randomUUID(), "p" + index, "17-1." + index, kp(new BigDecimal(index)), index % 10 == 0 ? 2 : 1, null, state,
                state == AssetCheckState.CHECKED ? LocalDate.of(2026, 2, 3) : null, null, matches);
    }

    private static MapEquipment equipment(CatenaryAssetType type, String name, String position, AssetCheckState state, boolean matches) {
        return new MapEquipment(UUID.randomUUID(), name, type, name, kp(new BigDecimal(position)), new BigDecimal(position), null, false, null, state,
                null, null, matches);
    }

    private static MapDefect defect(String code, DefectSeverity severity, MapPole pole, int position, LocalDate resolvedOn, boolean matches) {
        boolean open = resolvedOn == null;
        return new MapDefect(UUID.randomUUID(), code, severity, open ? DefectStatus.OPEN : DefectStatus.RESOLVED, open, "Broken dropper",
                Instant.parse("2026-02-19T02:00:00Z"), open ? null : Instant.parse(resolvedOn + "T02:00:00Z"), open ? 40 : 10, null, pole.id(), pole.name(),
                CatenaryAssetType.PROFILE, pole.kp(), new BigDecimal(position), null, null, matches);
    }

    private static BigDecimal kp(BigDecimal position) {
        return FIRST_KP.add(position.multiply(new BigDecimal("50")));
    }
}
