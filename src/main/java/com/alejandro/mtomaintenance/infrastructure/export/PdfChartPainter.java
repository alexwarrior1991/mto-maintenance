package com.alejandro.mtomaintenance.infrastructure.export;

import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Bars;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Donut;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Orientation;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Series;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Slice;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Tile;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Tiles;
import com.lowagie.text.Element;

import java.awt.Color;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** Las graficas del panel en el PDF: cifras, anillos y barras. Cada una llena el lienzo que se le da. */
final class PdfChartPainter {

    private static final float PADDING = 10f;
    private static final float TITLE_BASELINE = 17f;
    private static final float TITLE_SIZE = 9f;
    private static final float LABEL_SIZE = 7f;
    private static final float SWATCH = 6f;
    private static final float CORNER = 5f;
    /** Donde empieza lo dibujado, debajo del titulo y de la leyenda. */
    private static final float BODY_TOP = 40f;

    private PdfChartPainter() {
    }

    // -------------------------------------------------------------------------------------- cifras

    static void paint(PdfCanvas canvas, Tiles figure) {
        float gap = 8f;
        int count = figure.tiles().size();
        float tileWidth = (canvas.width() - gap * (count - 1)) / count;
        for (int index = 0; index < count; index++) {
            tile(canvas, figure.tiles().get(index), index * (tileWidth + gap), tileWidth);
        }
    }

    private static void tile(PdfCanvas canvas, Tile tile, float x, float width) {
        canvas.roundedRectangle(x + 0.5f, 0.5f, width - 1, canvas.height() - 1, CORNER, Color.WHITE, PdfCanvas.HAIRLINE);
        float available = width - 2 * PADDING;
        canvas.text(PdfCanvas.fit(tile.label(), LABEL_SIZE, false, available), x + PADDING, 15, LABEL_SIZE, false, PdfCanvas.MUTED, Element.ALIGN_LEFT);
        canvas.text(PdfCanvas.fit(tile.value(), 17, true, available), x + PADDING, 35, 17, true, PdfCanvas.BRAND, Element.ALIGN_LEFT);
        canvas.text(PdfCanvas.fit(tile.note(), LABEL_SIZE, false, available), x + PADDING, 48, LABEL_SIZE, false, PdfCanvas.MUTED, Element.ALIGN_LEFT);
    }

    // -------------------------------------------------------------------------------------- anillo

    static void paint(PdfCanvas canvas, Donut figure) {
        card(canvas, figure.title());
        float radius = Math.min((canvas.height() - BODY_TOP) / 2 - PADDING, canvas.width() * 0.22f);
        float centerX = PADDING + radius + 2;
        float centerY = BODY_TOP - 8 + (canvas.height() - BODY_TOP) / 2;
        ring(canvas, figure, centerX, centerY, radius);
        canvas.text(figure.center(), centerX, centerY + 3, 13, true, PdfCanvas.INK, Element.ALIGN_CENTER);
        canvas.text(figure.caption(), centerX, centerY + 12, 6.5f, false, PdfCanvas.MUTED, Element.ALIGN_CENTER);
        shares(canvas, figure, centerX + radius + 12, centerY);
    }

    private static void ring(PdfCanvas canvas, Donut figure, float centerX, float centerY, float radius) {
        long total = figure.total();
        if (total == 0) {
            segment(canvas, centerX, centerY, radius, 0, 1, PdfCanvas.HAIRLINE);
            return;
        }
        double from = 0;
        for (Slice slice : figure.slices()) {
            double to = from + (double) slice.value() / total;
            if (slice.value() > 0) {
                segment(canvas, centerX, centerY, radius, from, to, PdfCanvas.color(slice.tone()));
            }
            from = to;
        }
    }

    /** Un trozo del anillo, de una fraccion de la vuelta a otra, desde arriba y en el sentido de las agujas del reloj. */
    private static void segment(PdfCanvas canvas, float centerX, float centerY, float radius, double from, double to, Color color) {
        int steps = Math.max(2, (int) Math.ceil((to - from) * 90));
        float inner = radius * 0.62f;
        float[] points = new float[4 * (steps + 1)];
        for (int step = 0; step <= steps; step++) {
            double angle = 2 * Math.PI * (from + (to - from) * step / steps);
            float sin = (float) Math.sin(angle);
            float cos = (float) Math.cos(angle);
            points[2 * step] = centerX + radius * sin;
            points[2 * step + 1] = centerY - radius * cos;
            points[points.length - 2 * step - 2] = centerX + inner * sin;
            points[points.length - 2 * step - 1] = centerY - inner * cos;
        }
        // El borde blanco es el hueco entre trozos.
        canvas.polygon(points, color, Color.WHITE, 1.4f);
    }

    private static void shares(PdfCanvas canvas, Donut figure, float x, float centerY) {
        float step = 17f;
        float y = centerY - step * (figure.slices().size() - 1) / 2f;
        float right = canvas.width() - PADDING;
        for (Slice slice : figure.slices()) {
            canvas.rectangle(x, y - SWATCH + 1, SWATCH, SWATCH, PdfCanvas.color(slice.tone()));
            String value = slice.value() + " · " + percent(slice.value(), figure.total());
            canvas.text(value, right, y, LABEL_SIZE, true, PdfCanvas.INK, Element.ALIGN_RIGHT);
            canvas.text(PdfCanvas.fit(slice.label(), LABEL_SIZE, false, right - PdfCanvas.widthOf(value, LABEL_SIZE, true) - x - SWATCH - 8),
                    x + SWATCH + 4, y, LABEL_SIZE, false, PdfCanvas.INK, Element.ALIGN_LEFT);
            y += step;
        }
    }

    static String percent(long part, long total) {
        return total == 0 ? "0%" : BigDecimal.valueOf(100 * part).divide(BigDecimal.valueOf(total), 0, RoundingMode.HALF_UP) + "%";
    }

    // -------------------------------------------------------------------------------------- barras

    static void paint(PdfCanvas canvas, Bars figure) {
        card(canvas, figure.title());
        legend(canvas, figure);
        if (figure.categories().isEmpty()) {
            canvas.text("Nothing to show for these filters", canvas.width() / 2, canvas.height() / 2, LABEL_SIZE, false, PdfCanvas.MUTED, Element.ALIGN_CENTER);
        } else if (figure.orientation() == Orientation.HORIZONTAL) {
            horizontal(canvas, figure);
        } else {
            vertical(canvas, figure);
        }
    }

    private static void horizontal(PdfCanvas canvas, Bars figure) {
        List<String> names = figure.categories();
        float labels = Math.min(canvas.width() * 0.36f,
                (float) names.stream().mapToDouble(name -> PdfCanvas.widthOf(name, LABEL_SIZE, false)).max().orElse(0)) + 6;
        List<String> notes = notesOf(figure);
        float notesWidth = (float) notes.stream().mapToDouble(note -> PdfCanvas.widthOf(note, LABEL_SIZE, true)).max().orElse(0) + 6;
        float left = PADDING + labels;
        float available = canvas.width() - PADDING - notesWidth - left;
        float step = (canvas.height() - BODY_TOP - PADDING) / names.size();
        float thickness = Math.min(13f, step * 0.68f);
        long longest = Math.max(1, longest(figure));
        for (int category = 0; category < names.size(); category++) {
            float y = BODY_TOP + step * category + (step - thickness) / 2;
            float baseline = y + thickness / 2 + LABEL_SIZE * 0.35f;
            canvas.text(PdfCanvas.fit(names.get(category), LABEL_SIZE, false, labels - 6), left - 6, baseline, LABEL_SIZE, false, PdfCanvas.INK, Element.ALIGN_RIGHT);
            float x = left;
            for (Series series : figure.series()) {
                float length = available * series.values().get(category) / longest;
                canvas.rectangle(x, y, Math.max(0, length - 0.8f), thickness, PdfCanvas.color(series.tone(category)));
                x += length;
            }
            canvas.text(notes.get(category), canvas.width() - PADDING, baseline, LABEL_SIZE, true, PdfCanvas.INK, Element.ALIGN_RIGHT);
        }
    }

    /** Lo que se escribe al final de cada barra: lo que diga la figura o, si no dice nada, cuanto suma. */
    private static List<String> notesOf(Bars figure) {
        return figure.notes().isEmpty()
                ? IntStream.range(0, figure.categories().size()).mapToObj(category -> String.valueOf(sum(figure, category))).toList()
                : figure.notes();
    }

    private static void vertical(PdfCanvas canvas, Bars figure) {
        float bottom = canvas.height() - 22;
        float left = PADDING + 18;
        float right = canvas.width() - PADDING;
        float plot = bottom - BODY_TOP - 6;
        long top = niceTop(longest(figure));
        for (int tick = 0; tick <= 4; tick++) {
            if (top * tick % 4 != 0) {
                continue;
            }
            float y = bottom - plot * tick / 4;
            canvas.line(left, y, right, y, 0.5f, PdfCanvas.HAIRLINE);
            canvas.text(String.valueOf(top * tick / 4), left - 4, y + 2.4f, 6.5f, false, PdfCanvas.MUTED, Element.ALIGN_RIGHT);
        }
        int categories = figure.categories().size();
        float step = (right - left) / categories;
        int bars = figure.stacked() ? 1 : figure.series().size();
        float thickness = Math.min(16f, step * 0.72f / bars);
        int every = Math.max(1, (int) Math.ceil(categories * 26f / (right - left)));
        for (int category = 0; category < categories; category++) {
            float center = left + step * (category + 0.5f);
            column(canvas, figure, category, center - thickness * bars / 2, thickness, bottom, plot / top);
            if (category % every == 0) {
                canvas.text(figure.categories().get(category), center, canvas.height() - 10, 6.5f, false, PdfCanvas.MUTED, Element.ALIGN_CENTER);
            }
        }
    }

    private static void column(PdfCanvas canvas, Bars figure, int category, float left, float thickness, float bottom, float unit) {
        float x = left;
        float y = bottom;
        for (Series series : figure.series()) {
            long value = series.values().get(category);
            float length = value * unit;
            canvas.rectangle(x + 0.5f, y - length, thickness - 1, length, PdfCanvas.color(series.tone(category)));
            if (value > 0 && thickness >= 9) {
                boolean inside = figure.stacked();
                if (!inside || length > 9) {
                    canvas.text(String.valueOf(value), x + thickness / 2, inside ? y - length / 2 + 2 : y - length - 2, 6f, true,
                            inside ? Color.WHITE : PdfCanvas.INK, Element.ALIGN_CENTER);
                }
            }
            if (figure.stacked()) {
                y -= length;
            } else {
                x += thickness;
            }
        }
    }

    // --------------------------------------------------------------------------------------- comun

    private static void card(PdfCanvas canvas, String title) {
        canvas.roundedRectangle(0.5f, 0.5f, canvas.width() - 1, canvas.height() - 1, CORNER, Color.WHITE, PdfCanvas.HAIRLINE);
        canvas.text(PdfCanvas.fit(title, TITLE_SIZE, true, canvas.width() - 2 * PADDING), PADDING, TITLE_BASELINE, TITLE_SIZE, true, PdfCanvas.BRAND, Element.ALIGN_LEFT);
    }

    /** Solo con dos series o mas: con una, el titulo ya dice que es. */
    private static void legend(PdfCanvas canvas, Bars figure) {
        if (figure.series().size() < 2) {
            return;
        }
        float x = PADDING;
        for (Series series : figure.series()) {
            canvas.rectangle(x, TITLE_BASELINE + 7, SWATCH, SWATCH, PdfCanvas.color(series.tone(0)));
            canvas.text(series.name(), x + SWATCH + 3, TITLE_BASELINE + 13, 6.5f, false, PdfCanvas.MUTED, Element.ALIGN_LEFT);
            x += SWATCH + 3 + PdfCanvas.widthOf(series.name(), 6.5f, false) + 10;
        }
    }

    private static long longest(Bars figure) {
        List<Long> lengths = new ArrayList<>();
        for (int category = 0; category < figure.categories().size(); category++) {
            int index = category;
            lengths.add(figure.stacked() ? sum(figure, category)
                    : figure.series().stream().mapToLong(series -> series.values().get(index)).max().orElse(0));
        }
        return lengths.stream().mapToLong(Long::longValue).max().orElse(0);
    }

    private static long sum(Bars figure, int category) {
        return figure.series().stream().mapToLong(series -> series.values().get(category)).sum();
    }

    /** El tope del eje: el primero de 4, 8, 12, 20, 40, 80... que cubre el valor mas alto, para que las cuatro rayas sean enteras. */
    private static long niceTop(long highest) {
        long unit = 4;
        while (true) {
            for (long factor : new long[] {1, 2, 3, 5}) {
                if (unit * factor >= highest) {
                    return unit * factor;
                }
            }
            unit *= 10;
        }
    }
}
