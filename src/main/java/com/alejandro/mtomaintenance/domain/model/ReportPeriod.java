package com.alejandro.mtomaintenance.domain.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Los dias que cuenta el panel y el mapa, los dos incluidos.
 *
 * @param from el primero
 * @param to   el ultimo
 */
public record ReportPeriod(LocalDate from, LocalDate to) {

    /** Sesenta meses en una grafica ya no se leen: mas alla se pide por partes. */
    public static final int MAX_YEARS = 5;

    public ReportPeriod {
        if (from == null || to == null) {
            throw new IllegalArgumentException("A period needs its first and its last day");
        }
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("The period ends (" + to + ") before it starts (" + from + ")");
        }
        if (to.isAfter(from.plusYears(MAX_YEARS))) {
            throw new IllegalArgumentException("The period is longer than " + MAX_YEARS + " years");
        }
    }

    /** Sin fin, hasta hoy; sin principio, desde el 1 de enero del año en que acaba. */
    public static ReportPeriod of(LocalDate from, LocalDate to, LocalDate today) {
        LocalDate last = to == null ? (from != null && from.isAfter(today) ? from : today) : to;
        return new ReportPeriod(from == null ? last.withDayOfYear(1) : from, last);
    }

    public Instant start(ZoneId zone) {
        return from.atStartOfDay(zone).toInstant();
    }

    /** El primer instante que ya no es del periodo. */
    public Instant end(ZoneId zone) {
        return to.plusDays(1).atStartOfDay(zone).toInstant();
    }

    public boolean contains(LocalDate day) {
        return day != null && !day.isBefore(from) && !day.isAfter(to);
    }

    /** Los meses del periodo que ya han empezado: los de despues de hoy no tienen nada que contar. */
    public List<YearMonth> monthsUntil(LocalDate today) {
        List<YearMonth> months = new ArrayList<>();
        YearMonth last = YearMonth.from(to.isAfter(today) && !today.isBefore(from) ? today : to);
        for (YearMonth month = YearMonth.from(from); !month.isAfter(last); month = month.plusMonths(1)) {
            months.add(month);
        }
        return months;
    }
}
