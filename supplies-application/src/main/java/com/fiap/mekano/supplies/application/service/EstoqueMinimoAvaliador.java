package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.model.Estoque;
import com.fiap.mekano.supplies.domain.model.ItemRequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Optional;

/**
 * RN-038 / ADR-014: reavalia o estoque a cada movimentacao e na alteracao do minimo. Abre a
 * requisicao {@code ESTOQUE_MINIMO} quando {@code disponivel < minimo}, com {@code minimo > 0} e peca
 * ativa no Registry, desde que nao haja outra pendente (ABERTA ou ENVIADA) para a peca.
 */
@ApplicationScoped
public class EstoqueMinimoAvaliador {

    static final String OBSERVACAO_AUTOMATICA = "Abertura automática: disponível abaixo do estoque mínimo";

    private final RequisicaoCompraRepositoryPort requisicaoRepository;
    private final PecaCatalogoLotes catalogo;
    private final AberturaRequisicaoMinimo abertura;

    public EstoqueMinimoAvaliador(RequisicaoCompraRepositoryPort requisicaoRepository,
                                  PecaCatalogoLotes catalogo,
                                  AberturaRequisicaoMinimo abertura) {
        this.requisicaoRepository = requisicaoRepository;
        this.catalogo = catalogo;
        this.abertura = abertura;
    }

    /** @return a requisicao aberta, ou vazio quando nada foi aberto */
    public Optional<RequisicaoCompra> reavaliar(Estoque estoque) {
        if (!estoque.abaixoDoMinimo()) {
            return Optional.empty();
        }
        if (requisicaoRepository.existePendenteEstoqueMinimo(estoque.getPecaUuid())) {
            Log.debugf("Estoque minimo: ja ha requisicao pendente para pecaUuid=%s", estoque.getPecaUuid());
            return Optional.empty();
        }

        Optional<PecaCatalogItem> peca = catalogo.buscar(List.of(estoque.getPecaUuid())).pecas().stream()
                .filter(p -> p.uuid().equals(estoque.getPecaUuid()) && p.ativo())
                .findFirst();
        if (peca.isEmpty()) {
            Log.warnf("Estoque minimo: peca inexistente ou inativa, requisicao nao aberta: pecaUuid=%s",
                    estoque.getPecaUuid());
            return Optional.empty();
        }

        long quantidade = estoque.getEstoqueMinimo() - estoque.disponivel();
        ItemRequisicaoCompra item = ItemRequisicaoCompra.criar(peca.get().uuid(), peca.get().codigo(),
                peca.get().descricao(), quantidade, peca.get().valorUnitario());
        try {
            RequisicaoCompra aberta = abertura.abrir(
                    RequisicaoCompra.criarPorEstoqueMinimo(item, OBSERVACAO_AUTOMATICA));
            Log.infof("Requisicao ESTOQUE_MINIMO aberta: requisicaoUuid=%s, pecaUuid=%s, quantidade=%d",
                    aberta.getId(), estoque.getPecaUuid(), quantidade);
            return Optional.of(aberta);
        } catch (AppException ex) {
            if (ex.getStatus() == 409) {
                // Perdeu a corrida para o indice unico parcial: "ja ha pendente", sem erro (CR-005).
                Log.infof("Estoque minimo: pendente aberta concorrentemente para pecaUuid=%s",
                        estoque.getPecaUuid());
                return Optional.empty();
            }
            throw ex;
        }
    }
}
