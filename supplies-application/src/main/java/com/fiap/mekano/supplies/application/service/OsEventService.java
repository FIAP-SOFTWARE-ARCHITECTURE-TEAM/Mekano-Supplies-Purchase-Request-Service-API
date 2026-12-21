package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.exception.Messages;
import com.fiap.mekano.supplies.domain.model.Estoque;
import com.fiap.mekano.supplies.domain.model.ItemRequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.MovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.OrigemMovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.TipoMovimentoEstoque;
import com.fiap.mekano.supplies.domain.port.in.EstoqueServicePort;
import com.fiap.mekano.supplies.domain.port.in.ItemPedidoPeca;
import com.fiap.mekano.supplies.domain.port.in.MovimentarEstoqueCommand;
import com.fiap.mekano.supplies.domain.port.in.MovimentoEstoqueResult;
import com.fiap.mekano.supplies.domain.port.in.OsEvent;
import com.fiap.mekano.supplies.domain.port.in.OsEventHandlerPort;
import com.fiap.mekano.supplies.domain.port.in.ResultadoEvento;
import com.fiap.mekano.supplies.domain.port.out.EventPublisherPort;
import com.fiap.mekano.supplies.domain.port.out.MovimentoEstoqueRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogResult;
import com.fiap.mekano.supplies.domain.port.out.ProcessedEventsPort;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.ReservaRecusadaEvent;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Consumo dos eventos da OS (Saga coreografada, RN-049): reserva, baixa, liberacao, devolucao e
 * desfazer a baixa, tudo idempotente por {@code eventId} em {@code processed_events} na MESMA
 * transacao da mudanca de estoque (tudo ou nada, RN-010).
 *
 * <p>O saldo por OS e derivado do ledger (movimentos com {@code referenciaUuid = osUuid}):</p>
 * <ul>
 *   <li>reservado = RESERVA - LIBERACAO - CONSUMO;</li>
 *   <li>consumido = CONSUMO - CREDITO de origem EXTERNO.</li>
 * </ul>
 */
@ApplicationScoped
public class OsEventService implements OsEventHandlerPort {

    static final String STATUS_FINALIZADA = "FINALIZADA";
    static final String STATUS_EM_EXECUCAO = "EM_EXECUCAO";

    private final EstoqueServicePort estoqueService;
    private final MovimentoEstoqueRepositoryPort movimentoRepository;
    private final RequisicaoCompraRepositoryPort requisicaoRepository;
    private final ProcessedEventsPort processedEvents;
    private final EventPublisherPort eventPublisher;
    private final PecaCatalogoLotes catalogo;

    public OsEventService(EstoqueServicePort estoqueService,
                          MovimentoEstoqueRepositoryPort movimentoRepository,
                          RequisicaoCompraRepositoryPort requisicaoRepository,
                          ProcessedEventsPort processedEvents,
                          EventPublisherPort eventPublisher,
                          PecaCatalogoLotes catalogo) {
        this.estoqueService = estoqueService;
        this.movimentoRepository = movimentoRepository;
        this.requisicaoRepository = requisicaoRepository;
        this.processedEvents = processedEvents;
        this.eventPublisher = eventPublisher;
        this.catalogo = catalogo;
    }

    @Override
    @Transactional
    public ResultadoEvento processar(OsEvent evento) {
        validar(evento);
        if (!tratado(evento)) {
            Log.debugf("Evento ignorado pelo Supplies: eventType=%s, eventId=%s",
                    evento.eventType(), evento.eventId());
            return ResultadoEvento.IGNORADO;
        }
        if (processedEvents.jaProcessado(evento.eventId())) {
            Log.infof("Evento repetido ignorado: eventType=%s, eventId=%s", evento.eventType(), evento.eventId());
            return ResultadoEvento.DUPLICADO;
        }

        ResultadoEvento resultado = switch (evento.eventType()) {
            case OsEvent.RESERVA_PECAS_SOLICITADA -> reservar(evento);
            case OsEvent.OS_FINALIZADA -> consumir(evento);
            case OsEvent.OS_CANCELADA -> liberarEDevolver(evento);
            default -> desfazerBaixa(evento);
        };
        processedEvents.registrar(evento.eventId(), evento.eventType());
        return resultado;
    }

    private static boolean tratado(OsEvent evento) {
        return switch (evento.eventType()) {
            case OsEvent.RESERVA_PECAS_SOLICITADA, OsEvent.OS_FINALIZADA, OsEvent.OS_CANCELADA -> true;
            // So a compensacao da RN-014 (FINALIZADA -> EM_EXECUCAO); FINALIZADA -> ENTREGUE nunca desfaz.
            case OsEvent.OS_TRANSITIONED -> STATUS_FINALIZADA.equals(evento.statusAnterior())
                    && STATUS_EM_EXECUCAO.equals(evento.statusNovo());
            default -> false;
        };
    }

    // ---------------------------------------------------------------- reserva (RN-010, RN-011, RN-043)

    private ResultadoEvento reservar(OsEvent evento) {
        Map<UUID, Long> pedido = consolidar(evento.itens());
        if (pedido.isEmpty()) {
            return ResultadoEvento.PROCESSADO;
        }

        PecaCatalogResult resultado = catalogo.buscar(pedido.keySet());
        Map<UUID, PecaCatalogItem> pecas = new HashMap<>();
        resultado.pecas().forEach(p -> pecas.put(p.uuid(), p));

        List<ReservaRecusadaEvent.ItemRecusado> recusados = new ArrayList<>();
        for (UUID pecaUuid : pedido.keySet()) {
            PecaCatalogItem peca = pecas.get(pecaUuid);
            if (peca == null) {
                recusados.add(new ReservaRecusadaEvent.ItemRecusado(
                        pecaUuid, ReservaRecusadaEvent.MOTIVO_PECA_INEXISTENTE));
            } else if (!peca.ativo()) {
                recusados.add(new ReservaRecusadaEvent.ItemRecusado(
                        pecaUuid, ReservaRecusadaEvent.MOTIVO_PECA_INATIVA));
            }
        }
        if (!recusados.isEmpty()) {
            // Validacao antes de qualquer movimento: nenhum item do pedido chega a ser reservado (RN-010).
            eventPublisher.publicarReservaRecusada(new ReservaRecusadaEvent(
                    UUID.randomUUID(), evento.osUuid(), Instant.now(), evento.orcamentoUuid(),
                    evento.tipo(), recusados));
            Log.warnf("Reserva recusada: osUuid=%s, orcamentoUuid=%s, itensRecusados=%d",
                    evento.osUuid(), evento.orcamentoUuid(), recusados.size());
            return ResultadoEvento.RECUSADO;
        }

        String referencia = evento.orcamentoUuid() != null ? evento.orcamentoUuid().toString()
                : evento.eventId().toString();
        List<ItemRequisicaoCompra> faltantes = new ArrayList<>();
        for (Map.Entry<UUID, Long> item : pedido.entrySet()) {
            UUID pecaUuid = item.getKey();
            long quantidade = item.getValue();
            Estoque estoque = estoqueService.obterOuCriar(pecaUuid);
            long faltante = estoque.faltanteParaReserva(quantidade);

            MovimentoEstoqueResult movimento = estoqueService.aplicarMovimento(new MovimentarEstoqueCommand(
                    pecaUuid, TipoMovimentoEstoque.RESERVA, quantidade, OrigemMovimentoEstoque.EXTERNO,
                    evento.osUuid(), "os:%s:reserva:%s:%s".formatted(evento.osUuid(), referencia, pecaUuid)));
            if (faltante > 0 && !movimento.idempotente()) {
                PecaCatalogItem peca = pecas.get(pecaUuid);
                faltantes.add(ItemRequisicaoCompra.criar(pecaUuid, peca.codigo(), peca.descricao(),
                        faltante, peca.valorUnitario()));
            }
        }

        if (!faltantes.isEmpty()) {
            RequisicaoCompra requisicao = RequisicaoCompra.criarPorOrdemServico(faltantes, evento.osUuid(),
                    "Reserva sem saldo da OS " + evento.osUuid());
            requisicaoRepository.save(requisicao);
            Log.infof("Reserva pendente: requisicaoUuid=%s aberta para osUuid=%s, itens=%d",
                    requisicao.getId(), evento.osUuid(), faltantes.size());
        }
        estoqueService.reavaliarMinimo(pedido.keySet());
        return ResultadoEvento.PROCESSADO;
    }

    // ---------------------------------------------------------------- baixa (RN-036)

    private ResultadoEvento consumir(OsEvent evento) {
        SaldoOs saldo = saldoDaOs(evento.osUuid());
        for (Map.Entry<UUID, Long> reservado : saldo.reservado().entrySet()) {
            if (reservado.getValue() > 0) {
                aplicar(evento, TipoMovimentoEstoque.CONSUMO, reservado.getKey(), reservado.getValue(),
                        "os:%s:consumo:%s:%s".formatted(evento.osUuid(), evento.eventId(), reservado.getKey()));
            }
        }
        return ResultadoEvento.PROCESSADO;
    }

    // ---------------------------------------------------------------- cancelamento (RN-036, RN-004)

    private ResultadoEvento liberarEDevolver(OsEvent evento) {
        SaldoOs saldo = saldoDaOs(evento.osUuid());
        for (Map.Entry<UUID, Long> reservado : saldo.reservado().entrySet()) {
            if (reservado.getValue() > 0) {
                aplicar(evento, TipoMovimentoEstoque.LIBERACAO, reservado.getKey(), reservado.getValue(),
                        "os:%s:liberacao:%s".formatted(evento.osUuid(), reservado.getKey()));
            }
        }
        for (Map.Entry<UUID, Long> consumido : saldo.consumido().entrySet()) {
            if (consumido.getValue() > 0) {
                aplicar(evento, TipoMovimentoEstoque.CREDITO, consumido.getKey(), consumido.getValue(),
                        "os:%s:devolucao:%s".formatted(evento.osUuid(), consumido.getKey()));
            }
        }
        return ResultadoEvento.PROCESSADO;
    }

    // ---------------------------------------------------------------- compensacao (RN-014)

    private ResultadoEvento desfazerBaixa(OsEvent evento) {
        SaldoOs saldo = saldoDaOs(evento.osUuid());
        for (Map.Entry<UUID, Long> consumido : saldo.consumido().entrySet()) {
            if (consumido.getValue() > 0) {
                aplicar(evento, TipoMovimentoEstoque.CREDITO, consumido.getKey(), consumido.getValue(),
                        "os:%s:desfazer:%s:%s".formatted(evento.osUuid(), evento.eventId(), consumido.getKey()));
                aplicar(evento, TipoMovimentoEstoque.RESERVA, consumido.getKey(), consumido.getValue(),
                        "os:%s:rereserva:%s:%s".formatted(evento.osUuid(), evento.eventId(), consumido.getKey()));
            }
        }
        return ResultadoEvento.PROCESSADO;
    }

    // ---------------------------------------------------------------- apoio

    private void aplicar(OsEvent evento, TipoMovimentoEstoque tipo, UUID pecaUuid, long quantidade, String chave) {
        estoqueService.aplicarMovimento(new MovimentarEstoqueCommand(
                pecaUuid, tipo, quantidade, OrigemMovimentoEstoque.EXTERNO, evento.osUuid(), chave));
    }

    private SaldoOs saldoDaOs(UUID osUuid) {
        Map<UUID, Long> reservado = new TreeMap<>();
        Map<UUID, Long> consumido = new TreeMap<>();
        for (MovimentoEstoque m : movimentoRepository.findByReferenciaUuid(osUuid)) {
            long q = m.getQuantidade();
            switch (m.getTipo()) {
                case RESERVA -> reservado.merge(m.getPecaUuid(), q, Long::sum);
                case LIBERACAO -> reservado.merge(m.getPecaUuid(), -q, Long::sum);
                case CONSUMO -> {
                    reservado.merge(m.getPecaUuid(), -q, Long::sum);
                    consumido.merge(m.getPecaUuid(), q, Long::sum);
                }
                case CREDITO -> {
                    if (m.getOrigem() == OrigemMovimentoEstoque.EXTERNO) {
                        consumido.merge(m.getPecaUuid(), -q, Long::sum);
                    }
                }
                default -> { /* DEBITO nao e movimento da OS */ }
            }
        }
        return new SaldoOs(reservado, consumido);
    }

    private static Map<UUID, Long> consolidar(List<ItemPedidoPeca> itens) {
        Map<UUID, Long> pedido = new TreeMap<>(); // ordem estavel de UUID: locks sem deadlock
        for (ItemPedidoPeca item : itens) {
            if (item == null || item.pecaUuid() == null || item.quantidade() == null || item.quantidade() <= 0) {
                throw new AppException(400, Messages.get("estoque.evento.invalido", "item de peca invalido"));
            }
            pedido.merge(item.pecaUuid(), item.quantidade(), Long::sum);
        }
        return pedido;
    }

    private static void validar(OsEvent evento) {
        if (evento == null) {
            throw new AppException(400, Messages.get("estoque.evento.invalido", "evento ausente"));
        }
        if (evento.eventId() == null || evento.eventType() == null || evento.eventType().isBlank()
                || evento.osUuid() == null) {
            throw new AppException(400, Messages.get("estoque.evento.invalido", "eventId, eventType e osUuid"));
        }
    }

    private record SaldoOs(Map<UUID, Long> reservado, Map<UUID, Long> consumido) {
    }
}
