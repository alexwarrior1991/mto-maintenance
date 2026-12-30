package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.report.MaintenanceDashboardResponse;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapFilter;
import com.alejandro.mtomaintenance.application.dto.report.MaintenanceMapResponse;
import com.alejandro.mtomaintenance.application.service.MaintenanceOverviewService;
import com.alejandro.mtomaintenance.domain.model.KilometricRange;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.MaintenanceOverviewRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.OverviewScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
class MaintenanceOverviewServiceImpl implements MaintenanceOverviewService {

    private final MaintenanceOverviewReader reader;
    private final MaintenanceOverviewRepository repository;

    @Override
    @Transactional(readOnly = true)
    public MaintenanceDashboardResponse dashboard(Long executionPackageId, Long trackId, LocalDate from, LocalDate to) {
        OverviewScope scope = new OverviewScope(executionPackageId, trackId == null ? List.of() : List.of(trackId));
        return new DashboardAssembler(reader.read(scope, from, to), executionPackageId, trackId).assemble(Instant.now());
    }

    @Override
    @Transactional(readOnly = true)
    public MaintenanceMapResponse map(MaintenanceMapFilter filter) {
        if (filter.fromKp() != null && filter.toKp() != null) {
            DomainGuard.domain(() -> new KilometricRange(filter.fromKp(), filter.toKp()));
        }
        OverviewScope scope = new OverviewScope(filter.executionPackageId(), filter.trackIds());
        MaintenanceOverview overview = reader.read(scope, filter.from(), filter.to());
        return new MapAssembler(overview, repository.findTurnouts(scope), filter).assemble(Instant.now());
    }
}
