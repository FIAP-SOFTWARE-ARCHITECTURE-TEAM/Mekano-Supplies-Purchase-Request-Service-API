package com.fiap.mekano.supplies.domain.port.out;

/**
 * Publicacao de eventos do Supplies pelo outbox transacional: grava em outbox_events na MESMA
 * transacao da mudanca de negocio; um relay envia a os-inbound.fifo (RN-049).
 */
public interface EventPublisherPort {

    void publicarReservaRecusada(ReservaRecusadaEvent evento);
}
