package com.alejandro.mtomaintenance.infrastructure.export;

import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Bars;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Donut;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Orientation;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Series;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure.Slice;
import com.alejandro.mtomaintenance.application.dto.export.ReportTone;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xddf.usermodel.XDDFColor;
import org.apache.poi.xddf.usermodel.XDDFSolidFillProperties;
import org.apache.poi.xddf.usermodel.chart.AxisCrosses;
import org.apache.poi.xddf.usermodel.chart.AxisOrientation;
import org.apache.poi.xddf.usermodel.chart.AxisPosition;
import org.apache.poi.xddf.usermodel.chart.BarDirection;
import org.apache.poi.xddf.usermodel.chart.BarGrouping;
import org.apache.poi.xddf.usermodel.chart.ChartTypes;
import org.apache.poi.xddf.usermodel.chart.LegendPosition;
import org.apache.poi.xddf.usermodel.chart.XDDFBarChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFCategoryAxis;
import org.apache.poi.xddf.usermodel.chart.XDDFCategoryDataSource;
import org.apache.poi.xddf.usermodel.chart.XDDFChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFDataSourcesFactory;
import org.apache.poi.xddf.usermodel.chart.XDDFDoughnutChartData;
import org.apache.poi.xddf.usermodel.chart.XDDFNumericalDataSource;
import org.apache.poi.xddf.usermodel.chart.XDDFValueAxis;
import org.apache.poi.xssf.usermodel.XSSFChart;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.xmlbeans.XmlCursor;
import org.openxmlformats.schemas.drawingml.x2006.chart.CTBarChart;

import java.util.List;
import java.util.stream.IntStream;

/**
 * Las graficas del .xlsx, que son de Excel: sus datos van en una hoja aparte, una tabla por grafica, y la grafica los lee
 * de alli. Quien reciba el libro puede cambiar el tipo, copiarla a una presentacion o corregir una cifra.
 */
final class XlsxChartWriter {

    private static final int HOLE_SIZE = 62;
    private static final int GAP_WIDTH = 45;
    private static final double TITLE_POINTS = 11;
    private static final String CHART_NAMESPACE = "http://schemas.openxmlformats.org/drawingml/2006/chart";

    private final XSSFSheet sheet;
    private final XSSFSheet data;
    private final XlsxStyles styles;
    private int nextRow;

    XlsxChartWriter(XSSFSheet sheet, XSSFSheet data, XlsxStyles styles) {
        this.sheet = sheet;
        this.data = data;
        this.styles = styles;
        data.setColumnWidth(0, 34 * 256);
    }

    /** Donde quedaron los datos de una grafica en su hoja. */
    private record DataTable(int firstRow, int lastRow) {

        private CellRangeAddress column(int column) {
            return new CellRangeAddress(firstRow, lastRow, column, column);
        }
    }

    void write(Donut figure, XSSFClientAnchor anchor) {
        Series values = new Series(figure.title(), figure.slices().stream().map(Slice::tone).toList(), figure.slices().stream().map(Slice::value).toList());
        DataTable table = writeData(figure.title(), figure.slices().stream().map(Slice::label).toList(), List.of(values));
        XSSFChart chart = chart(figure.title() + ": " + figure.center() + " " + figure.caption(), anchor, true);
        XDDFDoughnutChartData doughnut = (XDDFDoughnutChartData) chart.createData(ChartTypes.DOUGHNUT, null, null);
        doughnut.setHoleSize(HOLE_SIZE);
        // Un anillo colorea sus trozos, no su serie.
        doughnut.setVaryColors(true);
        XDDFChartData.Series series = doughnut.addSeries(categories(table), values(table, 1));
        series.setTitle(figure.title(), null);
        for (int index = 0; index < figure.slices().size(); index++) {
            series.getDataPoint(index).setFillProperties(fill(figure.slices().get(index).tone()));
        }
        chart.plot(doughnut);
    }

    void write(Bars figure, XSSFClientAnchor anchor) {
        if (figure.categories().isEmpty()) {
            return;
        }
        DataTable table = writeData(figure.title(), figure.categories(), figure.series());
        XSSFChart chart = chart(figure.title(), anchor, figure.series().size() > 1);
        boolean horizontal = figure.orientation() == Orientation.HORIZONTAL;
        XDDFCategoryAxis categoryAxis = chart.createCategoryAxis(horizontal ? AxisPosition.LEFT : AxisPosition.BOTTOM);
        XDDFValueAxis valueAxis = chart.createValueAxis(horizontal ? AxisPosition.BOTTOM : AxisPosition.LEFT);
        valueAxis.setCrosses(AxisCrosses.AUTO_ZERO);
        valueAxis.setMinimum(0);
        if (horizontal) {
            // Excel pone la primera categoria abajo; asi se lee de arriba abajo, como la tabla.
            categoryAxis.setOrientation(AxisOrientation.MAX_MIN);
            valueAxis.setCrosses(AxisCrosses.MAX);
        }
        XDDFBarChartData bars = (XDDFBarChartData) chart.createData(ChartTypes.BAR, categoryAxis, valueAxis);
        bars.setBarDirection(horizontal ? BarDirection.BAR : BarDirection.COL);
        bars.setBarGrouping(figure.stacked() ? BarGrouping.STACKED : BarGrouping.CLUSTERED);
        bars.setGapWidth(GAP_WIDTH);
        bars.setVaryColors(false);
        for (int index = 0; index < figure.series().size(); index++) {
            paint(bars.addSeries(categories(table), values(table, index + 1)), figure.series().get(index), figure.categories().size());
        }
        chart.plot(bars);
        if (figure.stacked()) {
            overlapBars(chart);
        }
    }

    /**
     * Que los trozos de una barra apilada caigan uno encima de otro. Se escribe a mano porque el esquema reducido de POI
     * ({@code poi-ooxml-lite}) no trae el tipo de {@code c:overlap} y {@code setOverlap} falla al buscarlo; el completo son
     * dieciseis megas mas en la imagen por una sola propiedad. Va delante de los ejes, que es su sitio en el esquema.
     */
    private static void overlapBars(XSSFChart chart) {
        CTBarChart bars = chart.getCTChart().getPlotArea().getBarChartArray(0);
        try (XmlCursor cursor = bars.newCursor()) {
            cursor.toChild(CHART_NAMESPACE, "axId");
            cursor.beginElement("overlap", CHART_NAMESPACE);
            cursor.insertAttributeWithValue("val", "100");
        }
    }

    private static void paint(XDDFChartData.Series drawn, Series series, int categories) {
        drawn.setTitle(series.name(), null);
        drawn.setFillProperties(fill(series.tone(0)));
        if (series.tones().size() > 1) {
            IntStream.range(0, categories).forEach(category -> drawn.getDataPoint(category).setFillProperties(fill(series.tone(category))));
        }
    }

    private XSSFChart chart(String title, XSSFClientAnchor anchor, boolean withLegend) {
        XSSFChart chart = sheet.createDrawingPatriarch().createChart(anchor);
        chart.setTitleText(title);
        chart.getTitle().getBody().getParagraphs().forEach(paragraph -> paragraph.getTextRuns().forEach(run -> run.setFontSize(TITLE_POINTS)));
        chart.setTitleOverlay(false);
        if (withLegend) {
            chart.getOrAddLegend().setPosition(LegendPosition.BOTTOM);
        }
        return chart;
    }

    /** Los datos de una grafica: su titulo, los nombres de las series y una fila por categoria. */
    private DataTable writeData(String title, List<String> categories, List<Series> series) {
        write(data.createRow(nextRow).createCell(0), title, styles.label);
        Row header = data.createRow(nextRow + 1);
        for (int index = 0; index < series.size(); index++) {
            write(header.createCell(index + 1), series.get(index).name(), styles.tableHeader);
        }
        int first = nextRow + 2;
        for (int category = 0; category < categories.size(); category++) {
            Row row = data.createRow(first + category);
            write(row.createCell(0), categories.get(category), styles.text);
            for (int index = 0; index < series.size(); index++) {
                Cell cell = row.createCell(index + 1);
                cell.setCellValue(series.get(index).values().get(category));
                cell.setCellStyle(styles.integer);
            }
        }
        DataTable table = new DataTable(first, first + categories.size() - 1);
        nextRow = table.lastRow() + 2;
        return table;
    }

    private static void write(Cell cell, String text, CellStyle style) {
        cell.setCellValue(text);
        cell.setCellStyle(style);
    }

    private XDDFCategoryDataSource categories(DataTable table) {
        return XDDFDataSourcesFactory.fromStringCellRange(data, table.column(0));
    }

    private XDDFNumericalDataSource<Double> values(DataTable table, int column) {
        return XDDFDataSourcesFactory.fromNumericCellRange(data, table.column(column));
    }

    private static XDDFSolidFillProperties fill(ReportTone tone) {
        int rgb = tone.rgb();
        return new XDDFSolidFillProperties(XDDFColor.from(new byte[] {(byte) (rgb >> 16), (byte) (rgb >> 8), (byte) rgb}));
    }
}
