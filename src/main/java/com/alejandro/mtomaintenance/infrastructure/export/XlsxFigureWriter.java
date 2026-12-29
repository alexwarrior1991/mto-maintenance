package com.alejandro.mtomaintenance.infrastructure.export;

import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.FigureRow;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.FigureSlot;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Bars;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Donut;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Tile;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Tiles;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.TrackDiagram;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.TrackRibbons;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.util.Arrays;
import java.util.List;

/**
 * Pone las figuras de un informe en el libro: las cifras y las graficas, en la primera hoja; los datos de cada grafica, en
 * la suya, para que sigan siendo de Excel y se puedan tocar; y las vias, en hojas de celdas pintadas.
 */
final class XlsxFigureWriter {

    /** Divisible entre las figuras que van juntas: seis cifras, o tres graficas de 5, 3 y 3 partes. */
    private static final int GRID_COLUMNS = 24;
    private static final int GRID_CHARS = 8;
    private static final int CHART_ROWS = 16;
    private static final int TILE_ROWS = 3;
    private static final String CHART_DATA = "Chart data";
    private static final String TRACK_MAP = "Track map";

    private final XSSFWorkbook workbook;
    private final XSSFSheet sheet;
    private final XlsxStyles styles;
    private XlsxChartWriter charts;
    private XlsxTrackWriter tracks;

    XlsxFigureWriter(XSSFWorkbook workbook, XSSFSheet sheet, XlsxStyles styles) {
        this.workbook = workbook;
        this.sheet = sheet;
        this.styles = styles;
    }

    static int[] grid() {
        int[] chars = new int[GRID_COLUMNS];
        Arrays.fill(chars, GRID_CHARS);
        return chars;
    }

    void write(List<FigureRow> rows, int startRow) {
        sheet.setDisplayGridlines(false);
        int row = startRow;
        for (FigureRow figures : rows) {
            row += write(figures, row);
        }
        if (charts != null) {
            // Los datos de las graficas, los ultimos: son los que menos se abren.
            workbook.setSheetOrder(CHART_DATA, workbook.getNumberOfSheets() - 1);
        }
    }

    /** @return las filas de la hoja que ocupa, con su aire */
    private int write(FigureRow figures, int row) {
        int height = 0;
        int totalWeight = figures.slots().stream().mapToInt(FigureSlot::weight).sum();
        int weight = 0;
        for (FigureSlot slot : figures.slots()) {
            int from = GRID_COLUMNS * weight / totalWeight;
            weight += slot.weight();
            int to = GRID_COLUMNS * weight / totalWeight;
            height = Math.max(height, write(slot.figure(), new Area(row, from, to)));
        }
        return height;
    }

    /** Donde va una figura en la primera hoja; {@code toColumn} ya no es suya. */
    private record Area(int row, int fromColumn, int toColumn) {
    }

    private int write(ReportFigure figure, Area area) {
        return switch (figure) {
            case Tiles tiles -> writeTiles(tiles, area);
            case Donut donut -> {
                charts().write(donut, anchor(area));
                yield CHART_ROWS + 1;
            }
            case Bars bars -> {
                charts().write(bars, anchor(area));
                yield CHART_ROWS + 1;
            }
            case TrackRibbons ribbons -> {
                tracks().write(ribbons);
                yield 0;
            }
            case TrackDiagram diagram -> {
                tracks().write(diagram);
                yield 0;
            }
        };
    }

    private XSSFClientAnchor anchor(Area area) {
        return new XSSFClientAnchor(0, 0, 0, 0, area.fromColumn(), area.row(), area.toColumn(), area.row() + CHART_ROWS);
    }

    private int writeTiles(Tiles figure, Area area) {
        for (int line = 0; line < TILE_ROWS; line++) {
            sheet.createRow(area.row() + line);
        }
        int columns = (area.toColumn() - area.fromColumn()) / figure.tiles().size();
        for (int index = 0; index < figure.tiles().size(); index++) {
            Tile tile = figure.tiles().get(index);
            int column = area.fromColumn() + index * columns;
            tileCell(area.row(), column, columns, tile.label(), styles.tileText);
            tileCell(area.row() + 1, column, columns, tile.value(), styles.tileValue);
            tileCell(area.row() + 2, column, columns, tile.note(), styles.tileText);
        }
        return TILE_ROWS + 1;
    }

    private void tileCell(int row, int column, int columns, String text, CellStyle style) {
        Cell cell = sheet.getRow(row).createCell(column);
        cell.setCellValue(text);
        cell.setCellStyle(style);
        if (columns > 1) {
            sheet.addMergedRegion(new CellRangeAddress(row, row, column, column + columns - 1));
        }
    }

    // Las hojas de datos y de vias nacen con su primera figura: un informe sin graficas no lleva una hoja vacia.

    private XlsxChartWriter charts() {
        if (charts == null) {
            charts = new XlsxChartWriter(sheet, workbook.createSheet(CHART_DATA), styles);
        }
        return charts;
    }

    private XlsxTrackWriter tracks() {
        if (tracks == null) {
            tracks = new XlsxTrackWriter(workbook.createSheet(TRACK_MAP), styles);
        }
        return tracks;
    }
}
