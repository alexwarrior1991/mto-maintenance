package com.alejandro.mtomaintenance.infrastructure.export;

import com.alejandro.mtomaintenance.application.dto.export.ExportedReport;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument;
import com.alejandro.mtomaintenance.application.dto.export.ReportFormat;
import com.alejandro.mtomaintenance.application.dto.export.ReportMediaTypes;
import com.alejandro.mtomaintenance.application.dto.export.ReportValue;
import com.alejandro.mtomaintenance.application.service.ReportExporter;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Escribe el informe como un .xlsx con POI. Es el unico sitio del servicio que importa
 * {@code org.apache.poi}, y sirve a los tres informes porque todos llegan como
 * {@link ReportDocument}.
 *
 * <p>Una hoja por informe, con la cabecera en parejas etiqueta/valor arriba y la tabla debajo, que es
 * la forma que tenian las hojas a las que esto sustituye. El fichero se entrega al cliente, asi que
 * al abrirlo no hay que tocar nada: encabezados en negrita y congelados, autofiltro, anchos
 * calculados a partir del contenido, y fechas y numeros escritos como fechas y numeros.</p>
 *
 * <h2>Por que se congela tambien la cabecera del turno</h2>
 *
 * <p>Porque un .xlsx no sabe congelar una banda por el medio: el panel congelado siempre empieza en
 * A1, de modo que congelar la fila de encabezados arrastra todo lo que hay encima. La alternativa
 * —bajar la cabecera del turno a otra hoja— separaria el parte en dos. Se congela desde arriba y la
 * cabecera se dispone en varias parejas por fila, no en una columna de veintitres, para que el
 * bloque quede en siete filas y siga cabiendo media pantalla de datos.</p>
 */
@Component
class XlsxReportExporter implements ReportExporter {

    /** POI mide el ancho de columna en 1/256 de caracter de la fuente por defecto. */
    private static final int WIDTH_UNIT = 256;

    private static final int MIN_COLUMN_CHARS = 9;
    private static final int MAX_COLUMN_CHARS = 42;

    /** Una columna cuyo contenido pase de aqui ajusta el texto en vez de estirarse sin fin. */
    private static final int WRAP_FROM_CHARS = 28;

    private static final int PADDING_CHARS = 2;
    private static final int LABEL_CHARS = 22;
    private static final int VALUE_CHARS = 26;

    /** Tope de columnas que puede ocupar una etiqueta o un valor de la cabecera. */
    private static final int MAX_MERGE_COLUMNS = 8;

    private static final int DEFAULT_CHARS_OUTSIDE_TABLE = 10;

    /** Para Excel, un cero son todas las paginas de alto que hagan falta. */
    private static final short ANY_HEIGHT = 0;
    private static final short ONE_PAGE = 1;

    @Override
    public ReportFormat format() {
        return ReportFormat.XLSX;
    }

    @Override
    public ExportedReport export(ReportDocument document) {
        // El libro y sus estilos nacen y mueren aqui: un CellStyle esta atado a su Workbook, asi que
        // guardarlo en un campo del bean lo compartiria entre peticiones y corromperia los ficheros.
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet(WorkbookUtil.createSafeSheetName(document.sheetName()));
            XlsxStyles styles = new XlsxStyles(workbook);
            write(sheet, styles, document);
            // Las figuras se miran juntas: en una pagina, aunque sea a menor escala. Una tabla ocupa las que necesite.
            fitToOnePageWide(sheet, document.layout(), document.hasFigures() ? ONE_PAGE : ANY_HEIGHT);
            for (ReportDocument.Appendix appendix : document.appendices()) {
                writeAppendix(workbook.createSheet(sheetName(workbook, appendix.title())), styles, document, appendix);
            }
            if (document.hasFigures()) {
                // Detras de los anexos: sus hojas de datos son las ultimas, que es donde menos estorban.
                new XlsxFigureWriter(workbook, workbook.getSheetAt(0), styles).write(document.figures(), sheet.getLastRowNum() + 2);
            }

            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            workbook.write(bytes);
            return new ExportedReport(document.fileBaseName() + ".xlsx", ReportMediaTypes.XLSX, bytes.toByteArray());
        } catch (IOException exception) {
            // Un ByteArrayOutputStream no falla; queda por si POI la lanza al serializar el paquete.
            throw new IllegalStateException("The " + document.fileBaseName() + " workbook could not be written", exception);
        }
    }

    private static void write(Sheet sheet, XlsxStyles styles, ReportDocument document) {
        Columns columns = Columns.of(document);
        for (int column = 0; column < columns.chars().length; column++) {
            sheet.setColumnWidth(column, columns.chars()[column] * WIDTH_UNIT);
        }

        int rowIndex = 0;
        rowIndex = writeText(sheet, rowIndex, document.title(), styles.title);
        rowIndex = writeText(sheet, rowIndex, document.subtitle(), styles.subtitle);
        rowIndex++;

        rowIndex = writeFields(sheet, styles, columns, header(document), rowIndex);

        if (document.hasTable()) {
            rowIndex++;
            rowIndex = writeTable(sheet, styles, columns, document.table(), rowIndex);
        }

        if (!document.totals().isEmpty()) {
            rowIndex++;
            writeFields(sheet, styles, columns, document.totals(), rowIndex);
        }
    }

    /**
     * Un anexo en su propia hoja: el titulo del informe con el del anexo, y su tabla con los
     * encabezados congelados y su autofiltro, como la principal. En la misma hoja, debajo de los
     * totales, no podria tener ni lo uno ni lo otro: una hoja solo congela un panel y solo lleva un
     * autofiltro, y los dos son ya de la tabla principal.
     */
    private static void writeAppendix(Sheet sheet, XlsxStyles styles, ReportDocument document, ReportDocument.Appendix appendix) {
        Columns columns = Columns.of(appendix.table());
        for (int column = 0; column < columns.chars().length; column++) {
            sheet.setColumnWidth(column, columns.chars()[column] * WIDTH_UNIT);
        }
        int rowIndex = writeText(sheet, 0, document.title() + " — " + appendix.title(), styles.title);
        int headerRow = rowIndex + 1;
        writeTable(sheet, styles, columns, appendix.table(), headerRow);
        fitToOnePageWide(sheet, document.layout(), ANY_HEIGHT);
        sheet.setRepeatingRows(new CellRangeAddress(headerRow, headerRow, -1, -1));
    }

    /** Al imprimir la hoja, todas sus columnas en una pagina, y de alto las paginas que se digan. */
    private static void fitToOnePageWide(Sheet sheet, ReportDocument.Layout layout, short pagesTall) {
        PrintSetup print = sheet.getPrintSetup();
        print.setPaperSize(PrintSetup.A4_PAPERSIZE);
        print.setLandscape(layout == ReportDocument.Layout.LANDSCAPE);
        print.setFitWidth((short) 1);
        print.setFitHeight(pagesTall);
        sheet.setFitToPage(true);
    }

    /** El titulo del anexo como nombre de hoja, saneado y sin repetir uno que ya exista (Excel no admite dos iguales). */
    private static String sheetName(Workbook workbook, String title) {
        String base = WorkbookUtil.createSafeSheetName(title);
        String name = base;
        for (int suffix = 2; workbook.getSheet(name) != null; suffix++) {
            String tail = " (" + suffix + ")";
            name = base.substring(0, Math.min(base.length(), 31 - tail.length())) + tail;
        }
        return name;
    }

    /** La fecha de generacion se añade aqui, y no en las disposiciones, para que la lleven los tres. */
    private static List<ReportDocument.Field> header(ReportDocument document) {
        List<ReportDocument.Field> header = new ArrayList<>(document.header());
        header.add(new ReportDocument.Field("Generated", ReportValue.timestamp(document.generatedAt())));
        return header;
    }

    private static int writeText(Sheet sheet, int rowIndex, String text, CellStyle style) {
        if (text == null || text.isBlank()) {
            return rowIndex;
        }
        Cell cell = sheet.createRow(rowIndex).createCell(0);
        cell.setCellValue(text);
        cell.setCellStyle(style);
        return rowIndex + 1;
    }

    private static int writeFields(Sheet sheet, XlsxStyles styles, Columns columns, List<ReportDocument.Field> fields, int startRow) {
        int perRow = pairsPerRow(columns.chars().length);
        int rowIndex = startRow;
        Row row = null;
        int column = 0;

        for (int index = 0; index < fields.size(); index++) {
            if (index % perRow == 0) {
                row = sheet.createRow(rowIndex++);
                column = 0;
            }
            ReportDocument.Field field = fields.get(index);
            column = writeMerged(sheet, row, column, LABEL_CHARS, columns,
                    cell -> writeLabel(cell, field.label(), styles));
            column = writeMerged(sheet, row, column, VALUE_CHARS, columns,
                    cell -> writeValue(cell, field.value(), styles, false));
        }

        return rowIndex;
    }

    /**
     * Cuantas parejas etiqueta/valor caben en una fila de la cabecera. Con una sola pareja por fila,
     * las veintitres de un parte darian veintitres filas congeladas encima de la tabla.
     */
    private static int pairsPerRow(int columnCount) {
        return columnCount >= 8 ? 3 : columnCount >= 4 ? 2 : 1;
    }

    /**
     * Escribe una celda de la cabecera fusionando hacia la derecha hasta juntar el ancho pedido.
     *
     * <p>La cabecera comparte columnas con la tabla, y esas columnas estan dimensionadas para los
     * datos: "Measurement equipment" sobre la columna del numero de fila saldria cortado en cuanto la
     * celda de al lado tenga contenido. Cada llamada devuelve la primera columna libre, de modo que
     * dos fusiones de la misma fila no pueden solaparse —que es lo que POI rechaza en tiempo de
     * ejecucion— y la cabecera puede pasarse del ancho de la tabla sin problema: lo que limita una
     * region fusionada es la ultima columna de la hoja, no las que se hayan escrito.</p>
     */
    private static int writeMerged(Sheet sheet, Row row, int firstColumn, int chars, Columns columns, Consumer<Cell> write) {
        int lastColumn = firstColumn;
        int accumulated = columns.charsAt(firstColumn);

        while (accumulated < chars && lastColumn - firstColumn < MAX_MERGE_COLUMNS) {
            lastColumn++;
            accumulated += columns.charsAt(lastColumn);
        }

        write.accept(row.createCell(firstColumn));

        if (lastColumn > firstColumn) {
            sheet.addMergedRegion(new CellRangeAddress(row.getRowNum(), row.getRowNum(), firstColumn, lastColumn));
        }

        return lastColumn + 1;
    }

    private static int writeTable(Sheet sheet, XlsxStyles styles, Columns columns, ReportDocument.Table table, int startRow) {
        int headerRow = startRow;
        Row header = sheet.createRow(headerRow);
        for (int column = 0; column < table.columns().size(); column++) {
            Cell cell = header.createCell(column);
            cell.setCellValue(table.columns().get(column).header());
            cell.setCellStyle(styles.tableHeader);
        }

        int rowIndex = headerRow + 1;
        for (List<ReportValue> values : table.rows()) {
            Row row = sheet.createRow(rowIndex++);
            for (int column = 0; column < values.size(); column++) {
                writeValue(row.createCell(column), values.get(column), styles, columns.wraps()[column]);
            }
        }

        sheet.createFreezePane(0, headerRow + 1);
        // Con cero filas el rango es la propia fila de encabezados: un rango con lastRow < firstRow
        // seria un IllegalArgumentException, y la resta habitual (-1) lo produce justo en ese caso.
        sheet.setAutoFilter(new CellRangeAddress(headerRow, headerRow + table.rows().size(), 0, table.columns().size() - 1));

        if (table.rows().isEmpty()) {
            // Un libro con solo los encabezados se lee como un fichero truncado. La nota va por
            // debajo del rango del autofiltro: una region fusionada dentro del rango hace que Excel
            // proteste al abrirlo.
            Cell note = sheet.createRow(rowIndex).createCell(0);
            note.setCellValue("No rows for the requested filters.");
            note.setCellStyle(styles.note);
            sheet.addMergedRegion(new CellRangeAddress(rowIndex, rowIndex, 0, table.columns().size() - 1));
            rowIndex++;
        }

        return rowIndex;
    }

    private static void writeLabel(Cell cell, String label, XlsxStyles styles) {
        cell.setCellValue(label);
        cell.setCellStyle(styles.label);
    }

    /**
     * Sin {@code default}: {@link ReportValue} es sellada, asi que un tipo de valor nuevo deja de
     * compilar aqui en vez de salir por el {@code toString()} y convertir un numero en texto.
     */
    private static void writeValue(Cell cell, ReportValue value, XlsxStyles styles, boolean wrap) {
        switch (value) {
            case ReportValue.Empty ignored -> cell.setBlank();
            case ReportValue.Text text -> {
                cell.setCellValue(text.value());
                cell.setCellStyle(wrap ? styles.wrappedText : styles.text);
            }
            // Cada elemento en su linea dentro de la celda: los tipos de trabajo y los materiales de
            // una tarea se leen de un vistazo, y siguen siendo una sola celda que se puede filtrar.
            case ReportValue.TextList list -> {
                cell.setCellValue(String.join("\n", list.values()));
                cell.setCellStyle(styles.wrappedText);
            }
            case ReportValue.Flag flag -> {
                cell.setCellValue(flag.value());
                cell.setCellStyle(styles.text);
            }
            case ReportValue.Count count -> {
                cell.setCellValue(count.value());
                cell.setCellStyle(styles.integer);
            }
            case ReportValue.Decimal decimal -> {
                cell.setCellValue(decimal.value().doubleValue());
                cell.setCellStyle(styles.decimal(decimal.scale()));
            }
            // Se escribe la proporcion tal cual: el formato 0.0% ya la muestra multiplicada por cien.
            case ReportValue.Ratio ratio -> {
                cell.setCellValue(ratio.value().doubleValue());
                cell.setCellStyle(styles.ratio);
            }
            case ReportValue.Date date -> {
                cell.setCellValue(date.value());
                cell.setCellStyle(styles.date);
            }
            case ReportValue.Timestamp timestamp -> {
                cell.setCellValue(timestamp.value());
                cell.setCellStyle(styles.timestamp);
            }
        }
    }

    /**
     * Anchos y ajuste de texto de cada columna, medidos sobre el contenido.
     *
     * <p>No se usa {@code autoSizeColumn}: necesita las metricas de fuente de AWT, que una imagen
     * headless puede no traer, y entonces dimensionaria las columnas segun las fuentes que le hayan
     * quedado dentro. Contar caracteres da el mismo resultado en cualquier maquina.</p>
     */
    private record Columns(int[] chars, boolean[] wraps) {

        static Columns of(ReportDocument document) {
            if (document.hasFigures()) {
                // Las figuras se reparten sobre una cuadricula de columnas iguales.
                return new Columns(XlsxFigureWriter.grid(), new boolean[XlsxFigureWriter.grid().length]);
            }
            if (!document.hasTable()) {
                return new Columns(new int[] {LABEL_CHARS, VALUE_CHARS}, new boolean[] {false, false});
            }
            return of(document.table());
        }

        static Columns of(ReportDocument.Table table) {
            List<ReportDocument.Column> columns = table.columns();
            int[] measured = new int[columns.size()];
            for (int column = 0; column < columns.size(); column++) {
                measured[column] = columns.get(column).header().length();
            }
            for (List<ReportValue> row : table.rows()) {
                for (int column = 0; column < measured.length; column++) {
                    measured[column] = Math.max(measured[column], displayLength(row.get(column)));
                }
            }

            int[] chars = new int[measured.length];
            boolean[] wraps = new boolean[measured.length];
            for (int column = 0; column < measured.length; column++) {
                chars[column] = Math.clamp(measured[column] + PADDING_CHARS, MIN_COLUMN_CHARS, MAX_COLUMN_CHARS);
                wraps[column] = measured[column] > WRAP_FROM_CHARS;
            }
            return new Columns(chars, wraps);
        }

        /** Las columnas por las que la cabecera se pasa de la tabla no tienen ancho medido. */
        int charsAt(int column) {
            return column < chars.length ? chars[column] : DEFAULT_CHARS_OUTSIDE_TABLE;
        }
    }

    private static int displayLength(ReportValue value) {
        return switch (value) {
            case ReportValue.Empty ignored -> 0;
            case ReportValue.Text text -> text.value().length();
            case ReportValue.TextList list -> list.values().stream().mapToInt(String::length).max().orElse(0);
            case ReportValue.Flag ignored -> 5;
            case ReportValue.Count count -> String.valueOf(count.value()).length();
            case ReportValue.Decimal decimal ->
                    decimal.value().setScale(decimal.scale(), RoundingMode.HALF_UP).toPlainString().length();
            case ReportValue.Ratio ignored -> 7;
            case ReportValue.Date ignored -> 10;
            case ReportValue.Timestamp ignored -> 16;
        };
    }
}
