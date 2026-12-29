package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.export.ReportTone;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse.MapDefect;
import com.alejandro.mtomaintenance.domain.model.AssetCheckState;
import com.alejandro.mtomaintenance.domain.model.DefectAge;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAssetType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.DefectSeverity;

/** Como se llama y de que color es cada cosa en el panel y en el mapa impresos, que van en ingles. */
final class ReportLabels {

    private ReportLabels() {
    }

    /** El id de un paquete no tiene que ver con su nombre: sin el, se dice que es un id. */
    static String executionPackage(Long id, String name) {
        return name != null ? name : id == null ? "No package" : "Package #" + id;
    }

    static String track(Long id, String name) {
        return name != null ? name : id == null ? "No track" : "Track #" + id;
    }

    static String station(Long id, String name, String fullName) {
        String code = name == null ? "Station #" + id : name;
        return fullName == null ? code : code + " · " + fullName;
    }

    /** El de una fila: una cosa. */
    static String singular(CatenaryAssetType type) {
        return switch (type) {
            case PROFILE -> "Profile";
            case DISCONNECTOR -> "Disconnector";
            case SECTION_INSULATOR -> "Section insulator";
            case TRACK_SECTION -> "Track section";
        };
    }

    /** El de un recuento: las de esa clase. */
    static String of(CatenaryAssetType type) {
        return switch (type) {
            case PROFILE -> "Profiles";
            case DISCONNECTOR -> "Disconnectors";
            case SECTION_INSULATOR -> "Section insulators";
            case TRACK_SECTION -> "Track sections";
        };
    }

    static String of(AssetCheckState state) {
        return switch (state) {
            case CHECKED -> "Checked";
            case IN_PROGRESS -> "In progress";
            case PENDING -> "Pending";
        };
    }

    static String of(DefectSeverity severity) {
        return switch (severity) {
            case LOW -> "Low";
            case MEDIUM -> "Medium";
            case HIGH -> "High";
            case CRITICAL -> "Critical";
        };
    }

    static String of(DefectAge age) {
        return switch (age) {
            case UNDER_ONE_WEEK -> "Under 7 days";
            case UNDER_ONE_MONTH -> "7 to 30 days";
            case UNDER_THREE_MONTHS -> "1 to 3 months";
            case OVER_THREE_MONTHS -> "Over 3 months";
        };
    }

    /** Como estaba al acabar el periodo: uno que se resolvio despues, entonces seguia abierto. */
    static String situationOf(MapDefect defect) {
        if (!defect.open()) {
            return "Resolved";
        }
        return switch (defect.status()) {
            case IN_PROGRESS -> "In repair";
            case OPEN, RESOLVED, CLOSED, DISCARDED -> "Open";
        };
    }

    static ReportTone toneOf(AssetCheckState state) {
        return switch (state) {
            case CHECKED -> ReportTone.CHECKED;
            case IN_PROGRESS -> ReportTone.IN_PROGRESS;
            case PENDING -> ReportTone.PENDING;
        };
    }

    static ReportTone toneOf(DefectSeverity severity) {
        return switch (severity) {
            case LOW -> ReportTone.LOW;
            case MEDIUM -> ReportTone.MEDIUM;
            case HIGH -> ReportTone.HIGH;
            case CRITICAL -> ReportTone.CRITICAL;
        };
    }

    static ReportTone toneOf(DefectAge age) {
        return switch (age) {
            case UNDER_ONE_WEEK -> ReportTone.AGE_FIRST;
            case UNDER_ONE_MONTH -> ReportTone.AGE_SECOND;
            case UNDER_THREE_MONTHS -> ReportTone.AGE_THIRD;
            case OVER_THREE_MONTHS -> ReportTone.AGE_FOURTH;
        };
    }
}
