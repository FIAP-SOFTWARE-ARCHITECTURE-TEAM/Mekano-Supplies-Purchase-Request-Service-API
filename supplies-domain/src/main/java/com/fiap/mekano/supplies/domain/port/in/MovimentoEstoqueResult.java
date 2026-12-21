package com.fiap.mekano.supplies.domain.port.in;

import com.fiap.mekano.supplies.domain.model.MovimentoEstoque;

/**
 * Resultado de um movimento. {@code reservaPendente} e {@code quantidadeFaltante} so valem para
 * RESERVA sem saldo suficiente (RN-011): a parte sem cobertura abre requisicao ORDEM_SERVICO.
 */
public record MovimentoEstoqueResult(MovimentoEstoque movimento, boolean idempotente,
                                     boolean reservaPendente, long quantidadeFaltante) {

    public MovimentoEstoqueResult(MovimentoEstoque movimento, boolean idempotente) {
        this(movimento, idempotente, false, 0L);
    }
}
