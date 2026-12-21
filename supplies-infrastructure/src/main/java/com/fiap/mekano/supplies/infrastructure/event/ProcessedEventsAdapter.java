package com.fiap.mekano.supplies.infrastructure.event;

import com.fiap.mekano.supplies.domain.port.out.ProcessedEventsPort;
import com.fiap.mekano.supplies.infrastructure.entity.ProcessedEventEntity;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDateTime;
import java.util.UUID;

@ApplicationScoped
public class ProcessedEventsAdapter implements ProcessedEventsPort {

    private final ProcessedEventPanacheRepository repository;

    public ProcessedEventsAdapter(ProcessedEventPanacheRepository repository) {
        this.repository = repository;
    }

    @Override
    public boolean jaProcessado(UUID eventoId) {
        return repository.count("eventoId", eventoId) > 0;
    }

    @Override
    public void registrar(UUID eventoId, String tipoEvento) {
        ProcessedEventEntity entity = new ProcessedEventEntity();
        entity.setEventoId(eventoId);
        entity.setTipoEvento(tipoEvento);
        entity.setProcessadoEm(LocalDateTime.now());
        repository.persist(entity);
    }
}
