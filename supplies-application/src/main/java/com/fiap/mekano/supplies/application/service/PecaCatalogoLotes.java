package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.exception.Messages;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogPort;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogResult;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Consulta o catalogo do Registry respeitando o limite de 100 UUIDs por lote (C-03, RN-043).
 */
@ApplicationScoped
public class PecaCatalogoLotes {

    static final int TAMANHO_LOTE = 100;

    private final PecaCatalogPort catalogo;

    public PecaCatalogoLotes(PecaCatalogPort catalogo) {
        this.catalogo = catalogo;
    }

    public PecaCatalogResult buscar(Collection<UUID> pecaUuids) {
        List<UUID> unicas = new ArrayList<>(new LinkedHashSet<>(pecaUuids));
        List<PecaCatalogItem> pecas = new ArrayList<>();
        List<UUID> naoEncontradas = new ArrayList<>();
        for (int inicio = 0; inicio < unicas.size(); inicio += TAMANHO_LOTE) {
            List<UUID> lote = unicas.subList(inicio, Math.min(inicio + TAMANHO_LOTE, unicas.size()));
            PecaCatalogResult resultado = catalogo.buscarPorUuids(lote);
            if (resultado == null) {
                throw new AppException(503, Messages.get("registry.indisponivel"));
            }
            pecas.addAll(resultado.pecas());
            naoEncontradas.addAll(resultado.naoEncontradas());
        }
        return new PecaCatalogResult(pecas, naoEncontradas);
    }

    /** Recusa (404, ERR-033) a peca inexistente ou inativa; devolve o snapshot da peca ativa. */
    public PecaCatalogItem exigirAtiva(UUID pecaUuid) {
        PecaCatalogResult resultado = buscar(List.of(pecaUuid));
        return resultado.pecas().stream()
                .filter(p -> p.uuid().equals(pecaUuid) && p.ativo())
                .findFirst()
                .orElseThrow(() -> new AppException(404, Messages.get("estoque.peca.inativa", pecaUuid)));
    }
}
