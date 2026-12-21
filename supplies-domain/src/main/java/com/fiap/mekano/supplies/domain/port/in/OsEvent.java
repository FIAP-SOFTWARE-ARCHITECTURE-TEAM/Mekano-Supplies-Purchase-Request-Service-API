package com.fiap.mekano.supplies.domain.port.in;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Evento da OS consumido pelo Supplies (envelope comum, API_CONTRACTS §6.1).
 *
 * <p>Campos especificos: {@code orcamentoUuid}, {@code tipo} e {@code itens} em
 * {@code ReservaPecasSolicitada}; {@code statusAnterior} e {@code statusNovo} em
 * {@code OsTransitioned}.</p>
 */
public record OsEvent(
        UUID eventId,
        String eventType,
        UUID osUuid,
        Instant occurredAt,
        UUID orcamentoUuid,
        String tipo,
        List<ItemPedidoPeca> itens,
        String statusAnterior,
        String statusNovo
) {

    public static final String RESERVA_PECAS_SOLICITADA = "ReservaPecasSolicitada";
    public static final String OS_FINALIZADA = "OSFinalizada";
    public static final String OS_CANCELADA = "OSCancelada";
    public static final String OS_TRANSITIONED = "OsTransitioned";

    public OsEvent {
        itens = itens == null ? List.of() : List.copyOf(itens);
    }
}
