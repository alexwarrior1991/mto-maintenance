package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.team.MaintenanceTeamRequest;
import com.alejandro.mtomaintenance.application.dto.team.MaintenanceTeamResponse;
import com.alejandro.mtomaintenance.application.dto.team.TeamVehicleResponse;
import com.alejandro.mtomaintenance.application.exception.TeamOfResourcesException;
import com.alejandro.mtomaintenance.application.mapper.MaintenanceTeamMapper;
import com.alejandro.mtomaintenance.application.service.MaintenanceTeamService;
import com.alejandro.mtomaintenance.infrastructure.persistence.entity.MaintenanceTeam;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceTeamRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class MaintenanceTeamServiceImpl implements MaintenanceTeamService {

    private final MaintenanceTeamRepository repository;
    private final MaintenanceTeamMapper mapper;
    private final MaintenanceLookups lookups;

    /** Los equipos ya no se inventan aqui: se componen en mto-resources, de personas y de vehiculos. */
    static final String KEPT_IN_RESOURCES = "Teams are created and changed in Recursos > Organigrama (mto-resources), with their "
            + "leader, linemen, packages and vehicles: they arrive here by event";

    @Override
    @Transactional(readOnly = true)
    public MaintenanceTeamResponse create(MaintenanceTeamRequest request) {
        throw new TeamOfResourcesException(KEPT_IN_RESOURCES);
    }

    @Override
    @Transactional(readOnly = true)
    public MaintenanceTeamResponse update(UUID id, MaintenanceTeamRequest request) {
        MaintenanceTeam team = lookups.team(id);
        throw new TeamOfResourcesException("Team " + team.getCode() + (team.isSynchronized() ? " is kept by mto-resources. " : " is a local team of before. ")
                + KEPT_IN_RESOURCES);
    }

    @Override
    @Transactional(readOnly = true)
    public MaintenanceTeamResponse findById(UUID id) {
        MaintenanceTeam team = lookups.team(id);
        return mapper.toResponse(team, vehiclesByTeam(List.of(team)).getOrDefault(team.getId(), List.of()));
    }

    @Override
    @Transactional(readOnly = true)
    public List<MaintenanceTeamResponse> findAll() {
        List<MaintenanceTeam> teams = repository.findAll();
        Map<UUID, List<TeamVehicleResponse>> vehicles = vehiclesByTeam(teams);
        return teams.stream().map(team -> mapper.toResponse(team, vehicles.getOrDefault(team.getId(), List.of()))).toList();
    }

    /** Los vehiculos de esos equipos en una sola lectura, por codigo. */
    private Map<UUID, List<TeamVehicleResponse>> vehiclesByTeam(List<MaintenanceTeam> teams) {
        if (teams.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<TeamVehicleResponse>> byTeam = new HashMap<>();
        for (MaintenanceTeamRepository.TeamVehicleRow row : repository.findVehicles(teams.stream().map(MaintenanceTeam::getId).toList())) {
            byTeam.computeIfAbsent(row.getTeamId(), ignored -> new ArrayList<>())
                    .add(new TeamVehicleResponse(row.getVehicleId(), row.getCode(), Boolean.TRUE.equals(row.getMain())));
        }
        return byTeam;
    }
}
