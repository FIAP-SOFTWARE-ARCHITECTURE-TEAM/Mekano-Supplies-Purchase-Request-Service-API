package com.fiap.mekano.supplies.infrastructure.event;

import com.fiap.mekano.supplies.infrastructure.entity.ProcessedEventEntity;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;

@ApplicationScoped
public class ProcessedEventPanacheRepository implements PanacheRepository<ProcessedEventEntity> {
}
