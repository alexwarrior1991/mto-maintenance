package com.alejandro.mtomaintenance.application.dto.export;

import java.util.List;

/**
 * Algo que un informe enseña dibujado, sin saber con que se dibuja: el PDF traza vectores y el .xlsx pone graficas de
 * Excel sobre sus datos.
 *
 * <p>Es sellada por lo mismo que {@link ReportValue}: una figura nueva deja de compilar en cada exportador hasta que
 * alguien decide como se pinta.</p>
 */
public sealed interface ReportFigure {

    String title();

    /** Cifras sueltas, cada una con su etiqueta y lo que la explica. */
    record Tiles(String title, List<Tile> tiles) implements ReportFigure {

        public Tiles {
            tiles = List.copyOf(tiles);
        }
    }

    record Tile(String label, String value, String note) {
    }

    /**
     * El reparto de un total.
     *
     * @param center  lo que va en el hueco, casi siempre el total
     * @param caption lo que dice que es
     */
    record Donut(String title, String center, String caption, List<Slice> slices) implements ReportFigure {

        public Donut {
            slices = List.copyOf(slices);
        }

        public long total() {
            return slices.stream().mapToLong(Slice::value).sum();
        }
    }

    record Slice(String label, long value, ReportTone tone) {
    }

    /**
     * Barras: una serie por cosa que se cuenta y un valor por categoria en cada una.
     *
     * @param notes lo que se escribe al final de cada barra apilada (un porcentaje, un total); vacia, nada
     */
    record Bars(String title, Orientation orientation, boolean stacked, List<String> categories, List<Series> series, List<String> notes)
            implements ReportFigure {

        public Bars {
            categories = List.copyOf(categories);
            series = List.copyOf(series);
            notes = List.copyOf(notes);
            int expected = categories.size();
            if (series.stream().anyMatch(one -> one.values().size() != expected)) {
                throw new IllegalArgumentException("Every series of '" + title + "' needs one value per category: " + expected);
            }
            if (!notes.isEmpty() && notes.size() != expected) {
                throw new IllegalArgumentException("'" + title + "' needs one note per category or none: " + expected);
            }
        }
    }

    enum Orientation {
        /** Una fila por categoria: nombres largos, muchas categorias. */
        HORIZONTAL,
        /** Una columna por categoria: el tiempo. */
        VERTICAL
    }

    /** @param tones uno para toda la serie, o uno por categoria */
    record Series(String name, List<ReportTone> tones, List<Long> values) {

        public Series {
            tones = List.copyOf(tones);
            values = List.copyOf(values);
        }

        public Series(String name, ReportTone tone, List<Long> values) {
            this(name, List.of(tone), values);
        }

        public ReportTone tone(int category) {
            return tones.size() == 1 ? tones.getFirst() : tones.get(category);
        }
    }

    /** Todas las vias de un vistazo: una cinta por via, con una raya por poste y sus defectos encima. */
    record TrackRibbons(String title, List<Ribbon> ribbons) implements ReportFigure {

        public TrackRibbons {
            ribbons = List.copyOf(ribbons);
        }
    }

    record Ribbon(String name, String note, List<ReportTone> poles, List<Pin> pins) {

        public Ribbon {
            poles = List.copyOf(poles);
            pins = List.copyOf(pins);
        }
    }

    /**
     * Una via dibujada en planta: sus postes con sus mensulas, sus seccionadores, sus aisladores, sus estaciones y sus
     * defectos. Toda posicion es sobre el eje de los postes: el poste {@code i} esta en {@code i}.
     */
    record TrackDiagram(String title, String note, List<Pole> poles, List<Equipment> equipment, List<Zone> zones, List<Pin> pins)
            implements ReportFigure {

        public TrackDiagram {
            poles = List.copyOf(poles);
            equipment = List.copyOf(equipment);
            zones = List.copyOf(zones);
            pins = List.copyOf(pins);
        }
    }

    /** @param faded lo que no casa con los filtros: se dibuja, apagado, para no perder donde esta lo que si */
    record Pole(String name, String kp, int cantilevers, ReportTone tone, boolean faded) {
    }

    record Equipment(EquipmentKind kind, String name, double position, ReportTone tone, boolean faded) {
    }

    enum EquipmentKind {
        DISCONNECTOR,
        SECTION_INSULATOR
    }

    record Zone(String name, double from, double to) {
    }

    /**
     * Los defectos de un punto.
     *
     * @param open  verdadero si queda alguno abierto; si no, estan todos resueltos
     * @param count cuantos hay
     * @param codes sus codigos, para quien no puede pasar por encima
     */
    record Pin(double position, ReportTone tone, boolean open, int count, List<String> codes) {

        public Pin {
            codes = List.copyOf(codes);
        }
    }
}
