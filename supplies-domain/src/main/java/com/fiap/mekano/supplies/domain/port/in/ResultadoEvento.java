package com.fiap.mekano.supplies.domain.port.in;

/** Resultado do tratamento de um evento da OS. */
public enum ResultadoEvento {
    /** Efeito aplicado e evento registrado em processed_events. */
    PROCESSADO,
    /** Reserva recusada (peca inexistente ou inativa): ReservaPecasRecusada publicado via outbox. */
    RECUSADO,
    /** eventId ja processado: nada a fazer (idempotencia). */
    DUPLICADO,
    /** Tipo de evento (ou transicao) que nao interessa ao Supplies. */
    IGNORADO
}
