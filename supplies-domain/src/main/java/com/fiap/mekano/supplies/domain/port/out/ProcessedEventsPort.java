package com.fiap.mekano.supplies.domain.port.out;

import java.util.UUID;

/** Idempotencia do consumo de eventos (processed_events, mesma transacao da mudanca de negocio). */
public interface ProcessedEventsPort {

    boolean jaProcessado(UUID eventoId);

    void registrar(UUID eventoId, String tipoEvento);
}
