package com.fiap.mekano.supplies.domain.port.in;

import java.util.UUID;

/** Item de peca de um pedido de reserva vindo da OS (so pecas, com quantidade). */
public record ItemPedidoPeca(UUID pecaUuid, Long quantidade) {
}
