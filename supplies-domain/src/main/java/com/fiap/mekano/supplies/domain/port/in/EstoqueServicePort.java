package com.fiap.mekano.supplies.domain.port.in;

import com.fiap.mekano.supplies.domain.model.Estoque;
import com.fiap.mekano.supplies.domain.model.PageResult;

import java.util.UUID;

public interface EstoqueServicePort {

    Estoque obterOuCriar(UUID pecaUuid);

    /** RN-038: define ou altera o minimo (>= 0) e reavalia na hora. */
    Estoque definirMinimo(UUID pecaUuid, Long estoqueMinimo);

    /** RN-037: baixa manual (DEBITO, origem AJUSTE); exclusiva do almoxarife (perfil na camada REST). */
    MovimentoEstoqueResult baixaManual(UUID pecaUuid, Long quantidade, String motivo);

    /**
     * Movimento aplicado pelo uso operacional (POST /internal/estoque/movimentos): valida a peca no
     * Registry (RN-043). Os fluxos internos (NF, eventos da OS) usam {@link #aplicarMovimento}.
     */
    MovimentoEstoqueResult movimentar(MovimentarEstoqueCommand command);

    /**
     * Aplica o movimento no ledger sem consultar o Registry (peca ja validada pelo chamador) e SEM
     * reavaliar o estoque minimo: o chamador reavalia ao fim do caso de uso com {@link #reavaliarMinimo}.
     */
    MovimentoEstoqueResult aplicarMovimento(MovimentarEstoqueCommand command);

    /** RN-038: reavalia o estoque minimo das pecas (abre ESTOQUE_MINIMO se abaixo e sem pendente). */
    void reavaliarMinimo(java.util.Collection<UUID> pecaUuids);

    /** Consulta o saldo; recusa (404, ERR-033) peca inexistente ou inativa no Registry (RN-043). */
    Estoque buscar(UUID pecaUuid);

    PageResult<Estoque> listarAbaixoMinimo(int page, int size);
}
