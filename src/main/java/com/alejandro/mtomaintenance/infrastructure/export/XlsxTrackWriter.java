package com.alejandro.mtomaintenance.infrastructure.export;

import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Equipment;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.EquipmentKind;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Pin;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Pole;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Ribbon;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.TrackDiagram;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.TrackRibbons;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Zone;
import com.alejandro.mtomaintenance.application.dto.export.ReportTone;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Las vias en una hoja: una columna por poste, pintada como en el mapa. Son celdas y no un dibujo, asi que se filtran, se
 * copian y se amplian como cualquier otra.
 */
final class XlsxTrackWriter {

    private static final int WIDTH_UNIT = 256;
    private static final int NAME_CHARS = 26;
    private static final int NOTE_CHARS = 16;
    private static final int RIBBON_POLE_CHARS = 2;
    private static final int DIAGRAM_POLE_CHARS = 10;
    /** Las dos primeras columnas dicen que es cada fila. */
    private static final int FIRST_POLE = 2;
    private static final int STATION_RGB = 0xFCE4EC;
    private static final int FADED_RGB = 0xF1F5F3;

    private static final List<LegendEntry> STATES = List.of(new LegendEntry("Checked", ReportTone.CHECKED),
            new LegendEntry("In progress", ReportTone.IN_PROGRESS), new LegendEntry("Pending", ReportTone.PENDING));
    private static final List<LegendEntry> SEVERITIES = List.of(new LegendEntry("Critical defect", ReportTone.CRITICAL),
            new LegendEntry("High defect", ReportTone.HIGH), new LegendEntry("Medium defect", ReportTone.MEDIUM), new LegendEntry("Low defect", ReportTone.LOW));

    private record LegendEntry(String label, ReportTone tone) {
    }

    private final XSSFSheet sheet;
    private final XlsxStyles styles;
    private int nextRow;

    XlsxTrackWriter(XSSFSheet sheet, XlsxStyles styles) {
        this.sheet = sheet;
        this.styles = styles;
        sheet.setColumnWidth(0, NAME_CHARS * WIDTH_UNIT);
        sheet.setColumnWidth(1, NOTE_CHARS * WIDTH_UNIT);
        writeLegend();
        sheet.createFreezePane(FIRST_POLE, 0);
        // Una via larga ocupa varias paginas de ancho: en todas se repite que es cada fila.
        sheet.getPrintSetup().setPaperSize(PrintSetup.A4_PAPERSIZE);
        sheet.getPrintSetup().setLandscape(true);
        sheet.setRepeatingColumns(new CellRangeAddress(-1, -1, 0, FIRST_POLE - 1));
    }

    /** Los colores, con su nombre dentro: a la izquierda los de los postes y a la derecha los de los defectos. */
    private void writeLegend() {
        List<Row> rows = IntStream.rangeClosed(0, SEVERITIES.size()).<Row>mapToObj(sheet::createRow).toList();
        for (int index = 0; index < STATES.size(); index++) {
            write(rows.get(index), 0, STATES.get(index).label(), filled(STATES.get(index).tone(), false));
        }
        for (int index = 0; index < SEVERITIES.size(); index++) {
            write(rows.get(index), 1, SEVERITIES.get(index).label(), styles.filled(SEVERITIES.get(index).tone().rgb(), true));
        }
        write(rows.getLast(), 1, "Resolved defect", styles.filled(FADED_RGB, false));
        nextRow = rows.size() + 1;
    }

    /** Una via por fila, y encima los defectos de cada poste. */
    void write(TrackRibbons figure) {
        int poles = figure.ribbons().stream().mapToInt(ribbon -> ribbon.poles().size()).max().orElse(0);
        setPoleWidth(poles, RIBBON_POLE_CHARS);
        for (Ribbon ribbon : figure.ribbons()) {
            Row pins = sheet.createRow(nextRow++);
            writePins(pins, ribbon.pins(), ribbon.poles().size(), pin -> String.valueOf(pin.count()));
            Row states = sheet.createRow(nextRow++);
            write(states, 0, ribbon.name(), styles.label);
            write(states, 1, ribbon.note(), styles.text);
            for (int index = 0; index < ribbon.poles().size(); index++) {
                write(states, FIRST_POLE + index, "", styles.filled(ribbon.poles().get(index).rgb(), false));
            }
        }
    }

    /** Una via con todo lo suyo, cada cosa en su fila y en la columna de su poste. */
    void write(TrackDiagram diagram) {
        setPoleWidth(diagram.poles().size(), DIAGRAM_POLE_CHARS);
        Row title = sheet.createRow(nextRow++);
        write(title, 0, diagram.title(), styles.label);
        write(title, 1, diagram.note(), styles.text);
        writeStations(row("Station"), diagram);
        writePins(row("Defects"), diagram.pins(), diagram.poles().size(), pin -> String.join("\n", pin.codes()));
        writeEquipment(row("Section insulators"), diagram, EquipmentKind.SECTION_INSULATOR);
        Row poles = row("Profiles");
        Row kps = row("KP");
        Row cantilevers = row("Cantilevers");
        for (int index = 0; index < diagram.poles().size(); index++) {
            Pole pole = diagram.poles().get(index);
            write(poles, FIRST_POLE + index, pole.name(), filled(pole.tone(), pole.faded()));
            write(kps, FIRST_POLE + index, pole.kp(), styles.centered);
            Cell cell = cantilevers.createCell(FIRST_POLE + index);
            cell.setCellValue(pole.cantilevers());
            cell.setCellStyle(styles.centered);
        }
        writeEquipment(row("Disconnectors"), diagram, EquipmentKind.DISCONNECTOR);
        nextRow++;
    }

    private Row row(String name) {
        Row row = sheet.createRow(nextRow++);
        write(row, 0, name, styles.text);
        return row;
    }

    private void writeStations(Row row, TrackDiagram diagram) {
        for (Zone zone : diagram.zones()) {
            int from = column(zone.from(), diagram.poles().size());
            int to = column(zone.to(), diagram.poles().size());
            for (int column = from; column <= to; column++) {
                write(row, column, column == from ? zone.name() : "", styles.filled(STATION_RGB, false));
            }
        }
    }

    private void writeEquipment(Row row, TrackDiagram diagram, EquipmentKind kind) {
        Map<Integer, List<Equipment>> byColumn = diagram.equipment().stream()
                .filter(item -> item.kind() == kind)
                .collect(Collectors.groupingBy(item -> column(item.position(), diagram.poles().size()), TreeMap::new, Collectors.toList()));
        byColumn.forEach((column, items) -> write(row, column, items.stream().map(Equipment::name).collect(Collectors.joining("\n")),
                filled(items.getFirst().tone(), items.stream().allMatch(Equipment::faded))));
    }

    /** El color del mas grave; uno resuelto, el suyo sin rellenar: solo su texto. */
    private void writePins(Row row, List<Pin> pins, int poles, Function<Pin, String> text) {
        for (Pin pin : pins) {
            write(row, column(pin.position(), poles), text.apply(pin), pin.open() ? styles.filled(pin.tone().rgb(), true) : styles.filled(FADED_RGB, false));
        }
    }

    /** La columna del poste de esa posicion, o del que tiene delante lo que cae entre dos. */
    private static int column(double position, int poles) {
        return FIRST_POLE + Math.clamp((int) Math.floor(position), 0, Math.max(0, poles - 1));
    }

    private CellStyle filled(ReportTone tone, boolean faded) {
        return faded ? styles.filled(FADED_RGB, false) : styles.filled(tone.rgb(), tone == ReportTone.CHECKED);
    }

    private void setPoleWidth(int poles, int chars) {
        for (int index = 0; index < poles; index++) {
            sheet.setColumnWidth(FIRST_POLE + index, chars * WIDTH_UNIT);
        }
    }

    private static void write(Row row, int column, String text, CellStyle style) {
        Cell cell = row.createCell(column);
        cell.setCellValue(text);
        cell.setCellStyle(style);
    }
}
