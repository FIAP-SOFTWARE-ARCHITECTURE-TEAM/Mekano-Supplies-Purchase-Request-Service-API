package com.fiap.mekano.supplies.domain.model;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.exception.Messages;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.ToString;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Requisicao de compra de pecas/insumos.
 *
 * <p>Regras:</p>
 * <ul>
 *   <li>pelo menos 1 item e no maximo {@value #MAX_ITENS} (RN-045);</li>
 *   <li>quantidade maior que zero (validada no item) e sem peca duplicada;</li>
 *   <li>sequencia de negocio pendente, aprovada, recebida (RN-044): pendente = {@code ABERTA} ou
 *       {@code ENVIADA}; so o administrador aprova (RN-060, na camada REST); receber so a partir de
 *       {@code COMPRA_APROVADA};</li>
 *   <li>requisicao {@code ORDEM_SERVICO} nasce da reserva sem saldo e guarda a OS (RN-011, RN-044);</li>
 *   <li>requisicao {@code ESTOQUE_MINIMO} de uma unica peca guarda {@code pecaUuid} (RN-038, CR-005).</li>
 * </ul>
 */
@Getter
@Builder(access = AccessLevel.PRIVATE)
@ToString
public class RequisicaoCompra {

    public static final int MAX_ITENS = 100;

    private final UUID id;
    private final List<ItemRequisicaoCompra> itens;
    private final StatusRequisicao status;
    private final MotivoRequisicao motivo;
    private final String observacao;
    private final UUID osUuid;
    private final UUID pecaUuid;
    private final String aprovadoPor;
    private final LocalDateTime aprovadoEm;
    private final LocalDateTime createdAt;

    /** Criacao manual (API publica): sempre ABERTA e ESTOQUE_MINIMO. */
    public static RequisicaoCompra criar(List<ItemRequisicaoCompra> itens, String observacao) {
        validateItens(itens);
        return RequisicaoCompra.builder()
                .id(UUID.randomUUID())
                .itens(Collections.unmodifiableList(new ArrayList<>(itens)))
                .status(StatusRequisicao.ABERTA)
                .motivo(MotivoRequisicao.ESTOQUE_MINIMO)
                .observacao(observacao)
                .pecaUuid(itens.size() == 1 ? itens.get(0).getPecaUuid() : null)
                .createdAt(LocalDateTime.now())
                .build();
    }

    /** Abertura automatica pela reavaliacao do estoque minimo (RN-038): uma peca, ABERTA. */
    public static RequisicaoCompra criarPorEstoqueMinimo(ItemRequisicaoCompra item, String observacao) {
        if (item == null) {
            throw new AppException(400, Messages.get("requisicao_compra.itens.required"));
        }
        return criar(List.of(item), observacao);
    }

    /** Abertura pela reserva sem saldo de uma OS (RN-011, RN-044): ORDEM_SERVICO com OS_UUID, ABERTA. */
    public static RequisicaoCompra criarPorOrdemServico(List<ItemRequisicaoCompra> itens, UUID osUuid,
                                                        String observacao) {
        validateItens(itens);
        if (osUuid == null) {
            throw new AppException(400, Messages.get("requisicao_compra.os.required"));
        }
        return RequisicaoCompra.builder()
                .id(UUID.randomUUID())
                .itens(Collections.unmodifiableList(new ArrayList<>(itens)))
                .status(StatusRequisicao.ABERTA)
                .motivo(MotivoRequisicao.ORDEM_SERVICO)
                .observacao(observacao)
                .osUuid(osUuid)
                .createdAt(LocalDateTime.now())
                .build();
    }

    public static RequisicaoCompra reconstitute(UUID id, List<ItemRequisicaoCompra> itens,
                                                StatusRequisicao status, MotivoRequisicao motivo,
                                                String observacao, LocalDateTime createdAt) {
        return reconstitute(id, itens, status, motivo, observacao, null, null, null, null, createdAt);
    }

    public static RequisicaoCompra reconstitute(UUID id, List<ItemRequisicaoCompra> itens,
                                                StatusRequisicao status, MotivoRequisicao motivo,
                                                String observacao, UUID osUuid, UUID pecaUuid,
                                                String aprovadoPor, LocalDateTime aprovadoEm,
                                                LocalDateTime createdAt) {
        validateId(id);
        validateStatus(status);
        validateMotivo(motivo);
        validateItens(itens);

        return RequisicaoCompra.builder()
                .id(id)
                .itens(Collections.unmodifiableList(new ArrayList<>(itens)))
                .status(status)
                .motivo(motivo)
                .observacao(observacao)
                .osUuid(osUuid)
                .pecaUuid(pecaUuid)
                .aprovadoPor(aprovadoPor)
                .aprovadoEm(aprovadoEm)
                .createdAt(createdAt)
                .build();
    }

    /** Pendente = ABERTA ou ENVIADA (RN-044, CR-003). */
    public boolean pendente() {
        return status == StatusRequisicao.ABERTA || status == StatusRequisicao.ENVIADA;
    }

    public RequisicaoCompra enviar() {
        if (status != StatusRequisicao.ABERTA) {
            throw new AppException(409, Messages.get("requisicao_compra.transicao.invalida",
                    status.name(), StatusRequisicao.ENVIADA.name()));
        }
        return comStatus(StatusRequisicao.ENVIADA, aprovadoPor, aprovadoEm);
    }

    /** RN-060: leva de pendente a COMPRA_APROVADA registrando quem e quando; 409 (ERR-068) se nao pendente. */
    public RequisicaoCompra aprovar(String aprovador) {
        if (!pendente()) {
            throw new AppException(409, Messages.get("requisicao_compra.aprovacao.nao_pendente"));
        }
        if (aprovador == null || aprovador.isBlank()) {
            throw new AppException(400, Messages.get("requisicao_compra.aprovador.required"));
        }
        String nome = aprovador.trim();
        return comStatus(StatusRequisicao.COMPRA_APROVADA,
                nome.length() > 100 ? nome.substring(0, 100) : nome, LocalDateTime.now());
    }

    /** RN-044: receber so a partir de COMPRA_APROVADA; 409 (ERR-065) caso contrario. */
    public RequisicaoCompra receber() {
        if (status != StatusRequisicao.COMPRA_APROVADA) {
            throw new AppException(409, Messages.get("requisicao_compra.receber.sem_aprovacao"));
        }
        return comStatus(StatusRequisicao.PRODUTO_RECEBIDO, aprovadoPor, aprovadoEm);
    }

    public RequisicaoCompra cancelar() {
        if (motivo == MotivoRequisicao.ORDEM_SERVICO) {
            throw new AppException(409, Messages.get("requisicao_compra.cancelamento.os"));
        }
        if (status != StatusRequisicao.ABERTA) {
            throw new AppException(409, Messages.get("requisicao_compra.transicao.invalida",
                    status.name(), StatusRequisicao.CANCELADA.name()));
        }
        return comStatus(StatusRequisicao.CANCELADA, aprovadoPor, aprovadoEm);
    }

    private RequisicaoCompra comStatus(StatusRequisicao novoStatus, String novoAprovadoPor,
                                       LocalDateTime novoAprovadoEm) {
        return RequisicaoCompra.reconstitute(id, itens, novoStatus, motivo, observacao, osUuid, pecaUuid,
                novoAprovadoPor, novoAprovadoEm, createdAt);
    }

    private static void validateId(UUID id) {
        if (id == null) {
            throw new AppException(400, Messages.get("requisicao_compra.id.required"));
        }
    }

    private static void validateStatus(StatusRequisicao status) {
        if (status == null) {
            throw new AppException(400, Messages.get("requisicao_compra.status.required"));
        }
    }

    private static void validateMotivo(MotivoRequisicao motivo) {
        if (motivo == null) {
            throw new AppException(400, Messages.get("requisicao_compra.motivo.required"));
        }
    }

    private static void validateItens(List<ItemRequisicaoCompra> itens) {
        if (itens == null || itens.isEmpty()) {
            throw new AppException(400, Messages.get("requisicao_compra.itens.required"));
        }
        if (itens.size() > MAX_ITENS) {
            throw new AppException(400, Messages.get("requisicao_compra.itens.limite", MAX_ITENS));
        }

        Set<UUID> pecas = new HashSet<>();
        for (ItemRequisicaoCompra item : itens) {
            if (item == null) {
                throw new AppException(400, Messages.get("requisicao_compra.itens.required"));
            }
            if (!pecas.add(item.getPecaUuid())) {
                throw new AppException(400, Messages.get("requisicao_compra.itens.duplicados"));
            }
        }
    }
}
