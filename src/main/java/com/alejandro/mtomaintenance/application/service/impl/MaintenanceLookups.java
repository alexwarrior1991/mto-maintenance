package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.exception.AssetDisabledException;
import com.alejandro.mtomaintenance.application.exception.NotFoundException;
import com.alejandro.mtomaintenance.application.exception.TeamOfResourcesException;
import com.alejandro.mtomaintenance.application.exception.ValidationException;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CatenaryAsset;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.CrewPerson;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.InspectionTemplate;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceOrder;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceShift;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTaskType;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTeam;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryAssetRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CrewPersonRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InspectionTemplateRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOrderRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceShiftRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceTaskTypeRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceTeamRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Cargas por id con el 404 ya resuelto, compartidas por los servicios del paquete. */
@Component
@RequiredArgsConstructor
class MaintenanceLookups {

    private final CatenaryAssetRepository assetRepository;
    private final MaintenanceOrderRepository orderRepository;
    private final MaintenanceShiftRepository shiftRepository;
    private final MaintenanceTeamRepository teamRepository;
    private final MaintenanceTaskTypeRepository taskTypeRepository;
    private final InspectionTemplateRepository templateRepository;
    private final CrewPersonRepository personRepository;

    CatenaryAsset asset(UUID id) {
        return assetRepository.findById(id).orElseThrow(() -> new NotFoundException("Catenary asset", id));
    }

    /** Los activos de esos ids, como estan ahora, en una sola lectura. Sin ids no se pregunta nada. */
    List<CatenaryAsset> assets(Collection<UUID> ids) {
        return ids == null || ids.isEmpty() ? List.of() : assetRepository.findAllById(ids);
    }

    /** Un activo desactivado no admite ordenes ni inspecciones nuevas. */
    CatenaryAsset enabledAsset(UUID id) {
        CatenaryAsset asset = asset(id);
        if (!asset.isEnabled()) {
            throw new AssetDisabledException("Catenary asset " + asset.getCode() + " is disabled and cannot receive new work");
        }
        return asset;
    }

    MaintenanceOrder order(UUID id) {
        return orderRepository.findById(id).orElseThrow(() -> new NotFoundException("Maintenance order", id));
    }

    MaintenanceShift shift(UUID id) {
        return shiftRepository.findById(id).orElseThrow(() -> new NotFoundException("Maintenance shift", id));
    }

    MaintenanceTeam team(UUID id) {
        return teamRepository.findById(id).orElseThrow(() -> new NotFoundException("Maintenance team", id));
    }

    /**
     * El equipo que se le da a una orden o a un turno desde ahora: uno de mto-resources y activo. Uno
     * local, de antes, se queda en lo que ya lo lleva pero no recibe nada nuevo, y uno desactivado alli
     * tampoco: 409 {@code TEA-001}. El que la orden o el turno ya llevaba ({@code current}) no se vuelve a
     * mirar: los {@code PUT} lo mandan otra vez sin elegirlo.
     */
    MaintenanceTeam assignableTeam(UUID id, MaintenanceTeam current) {
        if (current != null && id.equals(current.getId())) {
            return current;
        }
        MaintenanceTeam team = team(id);
        if (!team.isSynchronized()) {
            throw new TeamOfResourcesException("Team " + team.getCode() + " is a local team of before, without people or vehicles of "
                    + "mto-resources: it takes no new orders or shifts. Create it in Recursos > Organigrama with the same code");
        }
        if (!Boolean.TRUE.equals(team.getActive())) {
            throw new TeamOfResourcesException("Team " + team.getCode() + " is deactivated in mto-resources (Recursos > Organigrama): "
                    + "it takes no new orders or shifts");
        }
        return team;
    }

    /**
     * El usuario al que se asigna una orden o una tarea cuando se da expresamente: el de una persona activa
     * de mto-resources, sin distinguir mayusculas como Keycloak, y tal como ella lo lleva. Si no, 400. Tampoco
     * vale el de una persona cuyo usuario esta desactivado en Keycloak ({@code userEnabled} a {@code false}:
     * no puede entrar, asi que no veria lo que se le asigna); si no se sabe ({@code null}), vale.
     */
    String assignableUser(String assignedUser) {
        String username = assignedUser.trim();
        CrewPerson person = personRepository.findByUsername(username)
                .filter(found -> Boolean.TRUE.equals(found.getActive()))
                .orElseThrow(() -> new ValidationException("assignedUser: " + username + " is not the user of an active person of "
                        + "mto-resources (Recursos > Personal)"));
        if (Boolean.FALSE.equals(person.getUserEnabled())) {
            throw new ValidationException("assignedUser: the user " + person.getUsername() + " of " + person.getCode()
                    + " is disabled in Keycloak (Usuarios): it cannot sign in");
        }
        return person.getUsername();
    }

    Optional<InspectionTemplate> activeTemplate(CatenaryAsset asset) {
        return templateRepository.findFirstByAssetTypeAndActiveTrueOrderByTemplateVersionDesc(asset.getType());
    }

    /** Resuelve codigos RG/RP; un codigo desconocido es un 400, no un silencio. */
    Set<MaintenanceTaskType> taskTypes(Collection<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return new LinkedHashSet<>();
        }
        List<String> normalized = codes.stream().map(String::trim).map(String::toUpperCase).distinct().toList();
        List<MaintenanceTaskType> found = taskTypeRepository.findByCodeIn(normalized);
        if (found.size() != normalized.size()) {
            List<String> missing = new ArrayList<>(normalized);
            found.forEach(type -> missing.remove(type.getCode()));
            throw new ValidationException("Unknown task type codes: " + String.join(", ", missing));
        }
        Set<MaintenanceTaskType> ordered = new LinkedHashSet<>();
        for (String code : normalized) {
            found.stream().filter(type -> type.getCode().equals(code)).findFirst().ifPresent(ordered::add);
        }
        return ordered;
    }
}
