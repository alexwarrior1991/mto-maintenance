package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectFigures;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByAge;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsByMonth;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.DefectsBySeverity;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse.OldestDefect;
import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.FoundDefect;
import com.alejandro.mtomaintenance.domain.model.DefectAge;
import com.alejandro.mtomaintenance.domain.model.ReportPeriod;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/** Las cuentas de los defectos de un periodo. */
final class DefectStatistics {

    private final List<FoundDefect> defects;

    DefectStatistics(List<FoundDefect> defects) {
        this.defects = defects;
    }

    DefectFigures figures() {
        long detected = count(FoundDefect::detectedInPeriod);
        long open = count(FoundDefect::open);
        long resolved = defects.size() - open;
        DefectStatistics critical = of(DefectSeverity.CRITICAL);
        return new DefectFigures(defects.size() - detected, detected, resolved, open, count(DefectStatistics::isBeingRepaired),
                Ratios.of(resolved, defects.size()), averageResolutionDays(), critical.averageResolutionDays(), critical.oldestOpen());
    }

    /** De la mas grave a la mas leve, con todas aunque no tengan ninguno: una grafica sin una barra no dice que es cero. */
    List<DefectsBySeverity> bySeverity() {
        return Arrays.stream(DefectSeverity.values())
                .sorted(Comparator.reverseOrder())
                .map(severity -> {
                    DefectFigures own = of(severity).figures();
                    return new DefectsBySeverity(severity, own.detected(), own.resolved(), own.open(), own.beingRepaired());
                })
                .toList();
    }

    List<DefectsByMonth> byMonth(ReportPeriod period, LocalDate today) {
        return period.monthsUntil(today).stream().map(month -> {
            LocalDate lastDay = month.atEndOfMonth().isAfter(period.to()) ? period.to() : month.atEndOfMonth();
            return new DefectsByMonth(month,
                    count(found -> found.detectedInPeriod() && isIn(month, found.detectedOn())),
                    count(found -> !found.open() && isIn(month, found.resolvedOn())),
                    count(found -> wasOpenOn(found, lastDay)));
        }).toList();
    }

    List<DefectsByAge> openByAge() {
        return Arrays.stream(DefectAge.values())
                .map(age -> new DefectsByAge(age, count(found -> found.open() && DefectAge.of(found.days()) == age)))
                .toList();
    }

    long openOf(DefectSeverity severity) {
        return count(found -> found.open() && found.defect().severity() == severity);
    }

    private DefectStatistics of(DefectSeverity severity) {
        return new DefectStatistics(defects.stream().filter(found -> found.defect().severity() == severity).toList());
    }

    private long count(Predicate<FoundDefect> condition) {
        return defects.stream().filter(condition).count();
    }

    private BigDecimal averageResolutionDays() {
        long resolved = count(found -> !found.open());
        if (resolved == 0) {
            return null;
        }
        long days = defects.stream().filter(found -> !found.open()).mapToLong(FoundDefect::days).sum();
        return BigDecimal.valueOf(days).divide(BigDecimal.valueOf(resolved), 1, RoundingMode.HALF_UP);
    }

    private OldestDefect oldestOpen() {
        return defects.stream()
                .filter(FoundDefect::open)
                .max(Comparator.comparingLong(FoundDefect::days))
                .map(found -> new OldestDefect(found.defect().id(), found.defect().code(), found.days()))
                .orElse(null);
    }

    private static boolean isBeingRepaired(FoundDefect found) {
        return found.open() && found.defect().status() == DefectStatus.IN_PROGRESS;
    }

    private static boolean isIn(YearMonth month, LocalDate day) {
        return month.equals(YearMonth.from(day));
    }

    private static boolean wasOpenOn(FoundDefect found, LocalDate day) {
        return !found.detectedOn().isAfter(day) && (found.resolvedOn() == null || found.resolvedOn().isAfter(day));
    }
}
