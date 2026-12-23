package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

/**
 * Persiste a requisicao automatica de estoque minimo em transacao PROPRIA: na corrida entre duas
 * movimentacoes, a violacao do indice unico parcial {@code ux_requisicoes_minimo_pendente} aborta
 * apenas esta transacao e nao a da movimentacao (RN-038, CR-005).
 */
@ApplicationScoped
public class AberturaRequisicaoMinimo {

    private final RequisicaoCompraRepositoryPort repository;

    public AberturaRequisicaoMinimo(RequisicaoCompraRepositoryPort repository) {
        this.repository = repository;
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public RequisicaoCompra abrir(RequisicaoCompra requisicao) {
        return repository.save(requisicao);
    }
}
