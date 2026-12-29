package com.alejandro.mtomaintenance.infrastructure.export;

import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.FigureRow;
import com.alejandro.mtomaintenance.application.dto.export.ReportDocument.FigureSlot;
import com.alejandro.mtomaintenance.application.dto.export.ReportFigure;
import com.lowagie.text.Document;
import com.lowagie.text.DocumentException;
import com.lowagie.text.Element;
import com.lowagie.text.Image;
import com.lowagie.text.pdf.PdfTemplate;
import com.lowagie.text.pdf.PdfWriter;

import java.awt.Color;
import java.util.List;
import java.util.function.Consumer;

/**
 * Pone las figuras de un informe en la pagina. Cada fila es un dibujo del ancho de la caja de texto que se añade como
 * una imagen: asi el documento sigue fluyendo y salta de pagina el solo, sin partir ninguna. Lo que cabe en una fila lo
 * pintan {@link PdfChartPainter} y {@link PdfTrackPainter}.
 */
final class PdfFigureWriter {

    private static final float BANNER_HEIGHT = 40f;
    private static final float TILES_HEIGHT = 56f;
    private static final float CHART_HEIGHT = 178f;
    private static final float GAP = 8f;

    private final Document pdf;
    private final PdfWriter writer;
    private final float width;

    PdfFigureWriter(Document pdf, PdfWriter writer) {
        this.pdf = pdf;
        this.writer = writer;
        this.width = pdf.right() - pdf.left();
    }

    /** La cabecera de la marca: verde oscuro con su raya, como la barra de las aplicaciones. */
    void writeBanner(String title, String subtitle, String generated) throws DocumentException {
        add(BANNER_HEIGHT, canvas -> {
            canvas.rectangle(0, 0, width, BANNER_HEIGHT - 3, PdfCanvas.BRAND);
            canvas.rectangle(0, BANNER_HEIGHT - 3, width, 3, new Color(0x5B, 0xC1, 0x83));
            canvas.text(title, 12, 17, 14, true, Color.WHITE, Element.ALIGN_LEFT);
            canvas.text(subtitle == null ? "" : subtitle, 12, 30, 8.5f, false, new Color(0xD5, 0xEF, 0xDE), Element.ALIGN_LEFT);
            canvas.text("Generated " + generated, width - 12, 30, 7.5f, false, new Color(0xD5, 0xEF, 0xDE), Element.ALIGN_RIGHT);
        });
    }

    void write(FigureRow row) throws DocumentException {
        if (row.slots().size() == 1 && row.slots().getFirst().figure() instanceof ReportFigure.TrackRibbons ribbons) {
            writeRibbons(ribbons);
        } else if (row.slots().size() == 1 && row.slots().getFirst().figure() instanceof ReportFigure.TrackDiagram diagram) {
            writeDiagram(diagram);
        } else {
            writeCharts(row.slots());
        }
    }

    private void writeCharts(List<FigureSlot> slots) throws DocumentException {
        boolean onlyTiles = slots.stream().allMatch(slot -> slot.figure() instanceof ReportFigure.Tiles);
        float height = onlyTiles ? TILES_HEIGHT : CHART_HEIGHT;
        float unit = (width - GAP * (slots.size() - 1)) / slots.stream().mapToInt(FigureSlot::weight).sum();
        add(height, canvas -> {
            float x = 0;
            for (FigureSlot slot : slots) {
                float slotWidth = unit * slot.weight();
                PdfTemplate template = writer.getDirectContent().createTemplate(slotWidth, height);
                paint(new PdfCanvas(template), slot.figure());
                canvas.place(template, x, 0);
                x += slotWidth + GAP;
            }
        });
    }

    private static void paint(PdfCanvas canvas, ReportFigure figure) {
        switch (figure) {
            case ReportFigure.Tiles tiles -> PdfChartPainter.paint(canvas, tiles);
            case ReportFigure.Donut donut -> PdfChartPainter.paint(canvas, donut);
            case ReportFigure.Bars bars -> PdfChartPainter.paint(canvas, bars);
            // Una via se reparte por filas y paginas: no cabe al lado de otra cosa.
            case ReportFigure.TrackRibbons ribbons -> throw alone(ribbons);
            case ReportFigure.TrackDiagram diagram -> throw alone(diagram);
        }
    }

    private static IllegalArgumentException alone(ReportFigure figure) {
        return new IllegalArgumentException("'" + figure.title() + "' needs a row of its own");
    }

    private void writeRibbons(ReportFigure.TrackRibbons figure) throws DocumentException {
        add(PdfTrackPainter.LEGEND_HEIGHT, canvas -> PdfTrackPainter.legend(canvas, figure.title()));
        for (ReportFigure.Ribbon ribbon : figure.ribbons()) {
            add(PdfTrackPainter.RIBBON_HEIGHT, canvas -> PdfTrackPainter.paint(canvas, ribbon));
        }
    }

    private void writeDiagram(ReportFigure.TrackDiagram diagram) throws DocumentException {
        for (int row = 0; row < PdfTrackPainter.rowsOf(diagram); row++) {
            int current = row;
            add(PdfTrackPainter.ROW_HEIGHT, canvas -> PdfTrackPainter.paint(canvas, diagram, current));
        }
    }

    /** Lo que se lee del dibujo de una via, una vez y antes del primero. */
    void writeTrackLegend() throws DocumentException {
        add(PdfTrackPainter.LEGEND_HEIGHT, canvas -> PdfTrackPainter.legend(canvas));
    }

    /** El aire de debajo va dentro del dibujo: OpenPDF no respeta el espacio que se le pone a una imagen. */
    private void add(float height, Consumer<PdfCanvas> drawing) throws DocumentException {
        PdfTemplate template = writer.getDirectContent().createTemplate(width, height + GAP);
        drawing.accept(new PdfCanvas(template));
        pdf.add(Image.getInstance(template));
    }
}
