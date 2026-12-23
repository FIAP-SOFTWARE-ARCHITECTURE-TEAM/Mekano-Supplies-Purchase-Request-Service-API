package com.fiap.mekano.supplies.domain.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Evento {@code ReservaPecasRecusada} (nome proposto, RN-043): o Supplies recusou a reserva porque
 * a peca nao existe ou esta inativa no Registry.
 */
public record ReservaRecusadaEvent(
        UUID eventId,
        UUID osUuid,
        Instant occurredAt,
        UUID orcamentoUuid,
        String tipo,
        List<ItemRecusado> itens
) {

    public static final String EVENT_TYPE = "ReservaPecasRecusada";
    public static final String MOTIVO_PECA_INEXISTENTE = "PECA_INEXISTENTE";
    public static final String MOTIVO_PECA_INATIVA = "PECA_INATIVA";

    public ReservaRecusadaEvent {
        itens = itens == null ? List.of() : List.copyOf(itens);
    }

    public record ItemRecusado(UUID pecaUuid, String motivo) {
    }
}
