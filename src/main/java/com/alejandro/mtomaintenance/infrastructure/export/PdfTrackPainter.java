package com.alejandro.mtomaintenance.infrastructure.export;

import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Equipment;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.EquipmentKind;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Pin;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Pole;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Ribbon;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.TrackDiagram;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Zone;
import com.alejandro.mtomaintenance.application.dto.export.ReportTone;
import com.lowagie.text.Element;

import java.awt.Color;
import java.util.List;

/**
 * Las vias en el PDF: cada una como una cinta, para verlas todas, y dibujada en planta por filas de postes, para leerla.
 * El dibujo es el del mapa de las aplicaciones con lo que sabe este servicio: los postes debajo de la via con sus
 * mensulas, los seccionadores en su poste, los aisladores sobre la via y los defectos encima.
 */
final class PdfTrackPainter {

    /** Cuantos postes van en una fila: con mas, sus nombres se pisan. */
    static final int POLES_PER_ROW = 28;
    static final float ROW_HEIGHT = 124f;
    static final float RIBBON_HEIGHT = 15f;
    static final float LEGEND_HEIGHT = 16f;

    private static final float MARGIN = 18f;
    private static final float PIN_RADIUS = 5f;

    // Las alturas de una fila, de arriba abajo.
    private static final float PIN_Y = 30f;
    private static final float ZONE_Y = 42f;
    private static final float TRACK_Y = 54f;
    private static final float POLE_Y = 76f;
    private static final float LABEL_Y = 106f;
    private static final float POLE_HALF = 5f;

    private static final Color RAIL = new Color(0x49, 0x50, 0x57);
    private static final Color WIRE = new Color(0x15, 0x65, 0xC0);
    private static final Color INSULATOR = new Color(0xC6, 0x28, 0x28);
    private static final Color ZONE_FILL = new Color(0xFC, 0xE4, 0xEC);
    private static final Color ZONE_INK = new Color(0xAD, 0x14, 0x57);

    private PdfTrackPainter() {
    }

    // --------------------------------------------------------------------------------------- cinta

    static void paint(PdfCanvas canvas, Ribbon ribbon) {
        float left = 118f;
        float right = canvas.width() - 96f;
        float top = 11f;
        float thickness = 8f;
        canvas.text(PdfCanvas.fit(ribbon.name(), 7.5f, true, left - 8), 0, top + 6.5f, 7.5f, true, PdfCanvas.INK, Element.ALIGN_LEFT);
        canvas.text(ribbon.note(), canvas.width(), top + 6.5f, 7f, false, PdfCanvas.MUTED, Element.ALIGN_RIGHT);
        int poles = ribbon.poles().size();
        if (poles == 0) {
            canvas.text("No poles", left, top + 6.5f, 7f, false, PdfCanvas.MUTED, Element.ALIGN_LEFT);
            return;
        }
        float step = (right - left) / poles;
        for (int index = 0; index < poles; index++) {
            // Un pelo de solape entre rayas del mismo color, para que el visor no pinte una costura blanca entre ellas.
            canvas.rectangle(left + index * step, top, step + 0.15f, thickness, PdfCanvas.color(ribbon.poles().get(index)));
        }
        for (Pin pin : ribbon.pins()) {
            float x = Math.clamp(left + (float) (pin.position() + 0.5) * step, left, right);
            pin(canvas, pin, x, 5f, 3f);
        }
    }

    // ------------------------------------------------------------------------------------- en planta

    static int rowsOf(TrackDiagram diagram) {
        return Math.max(1, Math.ceilDiv(diagram.poles().size(), POLES_PER_ROW));
    }

    /** Una fila de la via: los postes de {@code row * POLES_PER_ROW} en adelante, y lo que cae entre ellos. */
    static void paint(PdfCanvas canvas, TrackDiagram diagram, int row) {
        int first = row * POLES_PER_ROW;
        int last = Math.min(diagram.poles().size(), first + POLES_PER_ROW) - 1;
        Row axis = new Row(first, last, row == 0, row == rowsOf(diagram) - 1, (canvas.width() - 2 * MARGIN) / POLES_PER_ROW);
        if (row == 0) {
            canvas.text(diagram.title(), 0, 10, 9.5f, true, PdfCanvas.BRAND, Element.ALIGN_LEFT);
            canvas.text(diagram.note(), canvas.width(), 10, 7f, false, PdfCanvas.MUTED, Element.ALIGN_RIGHT);
        }
        diagram.zones().forEach(zone -> zone(canvas, axis, zone));
        for (int index = first; index <= last; index++) {
            pole(canvas, diagram.poles().get(index), axis.x(index));
        }
        track(canvas, axis);
        diagram.equipment().stream().filter(item -> axis.holds(item.position())).forEach(item -> equipment(canvas, axis, item));
        diagram.pins().stream().filter(pin -> axis.holds(pin.position())).forEach(pin -> pin(canvas, pin, axis.x(pin.position()), PIN_Y, PIN_RADIUS));
    }

    /** Los postes de una fila y donde cae cada posicion en ella. */
    private record Row(int first, int last, boolean isFirst, boolean isLast, float step) {

        float x(double position) {
            return MARGIN + (float) (position - first + 0.5) * step;
        }

        /** Lo que cae entre el ultimo poste de una fila y el primero de la siguiente va en la primera de las dos. */
        boolean holds(double position) {
            return (isFirst || position >= first) && (isLast || position < last + 1);
        }

        float start() {
            return x(first) - step / 2;
        }

        float end() {
            return x(Math.max(first, last)) + step / 2;
        }
    }

    private static void track(PdfCanvas canvas, Row axis) {
        canvas.line(axis.start(), TRACK_Y - 2.5f, axis.end(), TRACK_Y - 2.5f, 0.9f, RAIL);
        canvas.line(axis.start(), TRACK_Y + 2.5f, axis.end(), TRACK_Y + 2.5f, 0.9f, RAIL);
        canvas.line(axis.start(), TRACK_Y, axis.end(), TRACK_Y, 0.8f, WIRE);
    }

    private static void zone(PdfCanvas canvas, Row axis, Zone zone) {
        if (zone.to() < axis.first() - 0.5 || zone.from() > axis.last() + 0.5) {
            return;
        }
        float from = Math.max(axis.start(), axis.x(zone.from()) - axis.step() / 2);
        float to = Math.min(axis.end(), axis.x(zone.to()) + axis.step() / 2);
        canvas.rectangle(from, ZONE_Y + 3, to - from, 2 * (TRACK_Y - ZONE_Y - 3), ZONE_FILL);
        canvas.text(PdfCanvas.fit(zone.name(), 6.5f, true, Math.max(40, to - from)), from + 1, ZONE_Y + 1, 6.5f, true, ZONE_INK, Element.ALIGN_LEFT);
    }

    private static void pole(PdfCanvas canvas, Pole pole, float x) {
        int arms = Math.max(1, pole.cantilevers());
        for (int arm = 0; arm < arms; arm++) {
            float armX = x + (arm - (arms - 1) / 2f) * 3f;
            canvas.line(armX, POLE_Y - POLE_HALF, armX, TRACK_Y, 0.7f, pole.faded() ? PdfCanvas.HAIRLINE : WIRE);
        }
        Color fill = PdfCanvas.color(pole.tone(), pole.faded());
        canvas.roundedRectangle(x - POLE_HALF, POLE_Y - POLE_HALF, 2 * POLE_HALF, 2 * POLE_HALF, 1.5f, fill, pole.faded() ? PdfCanvas.HAIRLINE : RAIL);
        Color ink = pole.faded() ? PdfCanvas.FADED_INK : PdfCanvas.INK;
        canvas.text(pole.name(), x, LABEL_Y, 5.6f, true, ink, Element.ALIGN_CENTER);
        canvas.text(pole.kp(), x, LABEL_Y + 7, 5f, false, pole.faded() ? PdfCanvas.FADED_INK : PdfCanvas.MUTED, Element.ALIGN_CENTER);
    }

    private static void equipment(PdfCanvas canvas, Row axis, Equipment item) {
        float x = axis.x(item.position());
        Color fill = PdfCanvas.color(item.tone(), item.faded());
        if (item.kind() == EquipmentKind.DISCONNECTOR) {
            // Debajo de su poste, un rombo.
            float y = POLE_Y + 13;
            canvas.polygon(new float[] {x, y - 5, x + 5, y, x, y + 5, x - 5, y}, fill, item.faded() ? PdfCanvas.HAIRLINE : RAIL, 0.7f);
            return;
        }
        Color stroke = item.faded() ? PdfCanvas.HAIRLINE : INSULATOR;
        canvas.rectangle(x - 3.5f, TRACK_Y - 7, 7, 14, fill);
        canvas.line(x - 3.5f, TRACK_Y - 8, x - 3.5f, TRACK_Y + 8, 1.5f, stroke);
        canvas.line(x + 3.5f, TRACK_Y - 8, x + 3.5f, TRACK_Y + 8, 1.5f, stroke);
    }

    /** Relleno con el color de la gravedad si queda alguno abierto; hueco si estan resueltos. Con su numero si son varios. */
    private static void pin(PdfCanvas canvas, Pin pin, float x, float y, float radius) {
        Color color = PdfCanvas.color(pin.tone());
        canvas.circle(x, y, radius, pin.open() ? color : Color.WHITE, pin.open() ? Color.WHITE : color, pin.open() ? 0.6f : 1.1f);
        if (pin.count() > 1 && radius >= PIN_RADIUS) {
            canvas.text(String.valueOf(pin.count()), x, y + 2.2f, 6f, true, pin.open() ? Color.WHITE : color, Element.ALIGN_CENTER);
        }
    }

    // ------------------------------------------------------------------------------------- leyenda

    /** La de las cintas, detras de su titulo: no llevan ni seccionadores ni aisladores. */
    static void legend(PdfCanvas canvas, String title) {
        canvas.text(title, 0, 11, 10, true, PdfCanvas.BRAND, Element.ALIGN_LEFT);
        statesAndDefects(canvas, PdfCanvas.widthOf(title, 10, true) + 18);
    }

    /** La del dibujo de una via. */
    static void legend(PdfCanvas canvas) {
        float x = statesAndDefects(canvas, 0) + 8;
        canvas.polygon(new float[] {x + 4, 3.5f, x + 8, 7.5f, x + 4, 11.5f, x, 7.5f}, Color.WHITE, RAIL, 0.7f);
        x = label(canvas, "Disconnector", x + 11);
        canvas.line(x + 2, 3, x + 2, 12, 1.5f, INSULATOR);
        canvas.line(x + 6, 3, x + 6, 12, 1.5f, INSULATOR);
        label(canvas, "Section insulator", x + 11);
    }

    private static float statesAndDefects(PdfCanvas canvas, float from) {
        float x = from;
        for (LegendEntry entry : List.of(new LegendEntry("Checked", ReportTone.CHECKED), new LegendEntry("In progress", ReportTone.IN_PROGRESS),
                new LegendEntry("Pending", ReportTone.PENDING))) {
            canvas.rectangle(x, 4, 7, 7, PdfCanvas.color(entry.tone()));
            x = label(canvas, entry.text(), x + 10);
        }
        x += 8;
        for (LegendEntry entry : List.of(new LegendEntry("Low", ReportTone.LOW), new LegendEntry("Medium", ReportTone.MEDIUM),
                new LegendEntry("High", ReportTone.HIGH), new LegendEntry("Critical", ReportTone.CRITICAL))) {
            canvas.circle(x + 3.5f, 7.5f, 3.5f, PdfCanvas.color(entry.tone()), Color.WHITE, 0.4f);
            x = label(canvas, entry.text(), x + 10);
        }
        canvas.circle(x + 3.5f, 7.5f, 3f, Color.WHITE, PdfCanvas.MUTED, 1f);
        return label(canvas, "Resolved defect", x + 10);
    }

    private record LegendEntry(String text, ReportTone tone) {
    }

    private static float label(PdfCanvas canvas, String text, float x) {
        canvas.text(text, x, 10, 7f, false, PdfCanvas.INK, Element.ALIGN_LEFT);
        return x + PdfCanvas.widthOf(text, 7f, false) + 10;
    }
}
