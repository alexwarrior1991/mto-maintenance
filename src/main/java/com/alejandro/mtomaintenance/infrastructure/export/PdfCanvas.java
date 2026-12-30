package com.alejandro.mtomaintenance.infrastructure.export;

import com.alejandro.mtomaintenance.application.dto.export.ReportTone;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfTemplate;

import java.awt.Color;

/**
 * Un trozo de pagina donde dibujar con la {@code y} hacia abajo, como se piensa una grafica, y no hacia arriba, como
 * la guarda el PDF. Es lo unico que las figuras saben de OpenPDF: rectangulos, lineas, circulos y texto.
 */
final class PdfCanvas {

    static final Color INK = new Color(0x26, 0x32, 0x38);
    static final Color MUTED = new Color(0x5F, 0x6F, 0x67);
    static final Color HAIRLINE = new Color(0xDC, 0xE6, 0xE0);
    static final Color BRAND = new Color(0x0A, 0x55, 0x31);
    /** Lo escrito de lo que no casa: se lee, pero no llama. */
    static final Color FADED_INK = new Color(0xB4, 0xC2, 0xBA);
    static final Color BRAND_SOFT = new Color(0xEA, 0xF7, 0xEF);

    private static final float FADED_TOWARDS_WHITE = 0.72f;

    private final PdfTemplate content;
    private final float width;
    private final float height;

    PdfCanvas(PdfTemplate content) {
        this.content = content;
        this.width = content.getWidth();
        this.height = content.getHeight();
    }

    /** Pone un dibujo dentro de este, con su esquina de arriba a la izquierda en {@code (x, y)}. */
    void place(PdfTemplate drawing, float x, float y) {
        content.addTemplate(drawing, x, height - y - drawing.getHeight());
    }

    float width() {
        return width;
    }

    float height() {
        return height;
    }

    static Color color(ReportTone tone) {
        return new Color(tone.rgb());
    }

    /** El mismo color, apagado: lo que no casa con lo que se busca. */
    static Color color(ReportTone tone, boolean faded) {
        Color color = color(tone);
        return faded ? new Color(faded(color.getRed()), faded(color.getGreen()), faded(color.getBlue())) : color;
    }

    private static int faded(int channel) {
        return Math.round(channel + (255 - channel) * FADED_TOWARDS_WHITE);
    }

    void rectangle(float x, float y, float w, float h, Color fill) {
        if (w <= 0 || h <= 0) {
            return;
        }
        content.setColorFill(fill);
        content.rectangle(x, height - y - h, w, h);
        content.fill();
    }

    void roundedRectangle(float x, float y, float w, float h, float radius, Color fill, Color stroke) {
        content.setColorFill(fill);
        content.setColorStroke(stroke);
        content.setLineWidth(0.6f);
        content.roundRectangle(x, height - y - h, w, h, radius);
        content.fillStroke();
    }

    void line(float x1, float y1, float x2, float y2, float thickness, Color color) {
        content.setColorStroke(color);
        content.setLineWidth(thickness);
        content.moveTo(x1, height - y1);
        content.lineTo(x2, height - y2);
        content.stroke();
    }

    void circle(float x, float y, float radius, Color fill, Color stroke, float thickness) {
        content.setColorFill(fill);
        content.setColorStroke(stroke);
        content.setLineWidth(thickness);
        content.circle(x, height - y, radius);
        content.fillStroke();
    }

    /** Un poligono cerrado; {@code xy} son sus puntos, uno detras de otro. */
    void polygon(float[] xy, Color fill, Color stroke, float thickness) {
        content.setColorFill(fill);
        content.setColorStroke(stroke);
        content.setLineWidth(thickness);
        content.moveTo(xy[0], height - xy[1]);
        for (int index = 2; index < xy.length; index += 2) {
            content.lineTo(xy[index], height - xy[index + 1]);
        }
        content.closePathFillStroke();
    }

    /** @param y la linea base; {@code alignment}, de {@link com.lowagie.text.Element} */
    void text(String text, float x, float y, float size, boolean bold, Color color, int alignment) {
        content.beginText();
        content.setFontAndSize(ReportFonts.base(bold), size);
        content.setColorFill(color);
        content.showTextAligned(alignment, text, x, height - y, 0);
        content.endText();
    }

    static float widthOf(String text, float size, boolean bold) {
        return ReportFonts.base(bold).getWidthPoint(text, size);
    }

    /** El texto, recortado con puntos suspensivos si no cabe. */
    static String fit(String text, float size, boolean bold, float available) {
        if (text == null || widthOf(text, size, bold) <= available) {
            return text == null ? "" : text;
        }
        BaseFont font = ReportFonts.base(bold);
        int end = text.length();
        while (end > 0 && font.getWidthPoint(text.substring(0, end).stripTrailing() + "...", size) > available) {
            end--;
        }
        return end == 0 ? "" : text.substring(0, end).stripTrailing() + "...";
    }
}
