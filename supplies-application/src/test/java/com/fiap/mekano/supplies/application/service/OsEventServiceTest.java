package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.model.Estoque;
import com.fiap.mekano.supplies.domain.model.MotivoRequisicao;
import com.fiap.mekano.supplies.domain.model.MovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.OrigemMovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.TipoMovimentoEstoque;
import com.fiap.mekano.supplies.domain.port.in.EstoqueServicePort;
import com.fiap.mekano.supplies.domain.port.in.ItemPedidoPeca;
import com.fiap.mekano.supplies.domain.port.in.MovimentarEstoqueCommand;
import com.fiap.mekano.supplies.domain.port.in.MovimentoEstoqueResult;
import com.fiap.mekano.supplies.domain.port.in.OsEvent;
import com.fiap.mekano.supplies.domain.port.in.ResultadoEvento;
import com.fiap.mekano.supplies.domain.port.out.EventPublisherPort;
import com.fiap.mekano.supplies.domain.port.out.MovimentoEstoqueRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogResult;
import com.fiap.mekano.supplies.domain.port.out.ProcessedEventsPort;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.ReservaRecusadaEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OsEventServiceTest {

    private static final UUID OS = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID ORCAMENTO = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    private static final UUID PECA_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PECA_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Mock
    EstoqueServicePort estoqueService;
    @Mock
    MovimentoEstoqueRepositoryPort movimentoRepository;
    @Mock
    RequisicaoCompraRepositoryPort requisicaoRepository;
    @Mock
    ProcessedEventsPort processedEvents;
    @Mock
    EventPublisherPort eventPublisher;
    @Mock
    PecaCatalogoLotes catalogo;

    @InjectMocks
    OsEventService service;

    @BeforeEach
    void setUp() {
        when(processedEvents.jaProcessado(any())).thenReturn(false);
        when(catalogo.buscar(anyCollection())).thenAnswer(call -> {
            java.util.Collection<UUID> pedidas = call.getArgument(0);
            return new PecaCatalogResult(
                    pedidas.stream().map(u -> peca(u, true)).toList(), List.of());
        });
        when(estoqueService.aplicarMovimento(any(MovimentarEstoqueCommand.class)))
                .thenAnswer(call -> resultado(call.getArgument(0), false));
    }

    @Test
    @DisplayName("RN-010/011: reserva com saldo gera RESERVA EXTERNO por peca, sem requisicao")
    void reservaComSaldo() {
        when(estoqueService.obterOuCriar(PECA_A)).thenReturn(estoque(PECA_A, 10, 0));
        when(estoqueService.obterOuCriar(PECA_B)).thenReturn(estoque(PECA_B, 5, 0));

        var resultado = service.processar(reserva(new ItemPedidoPeca(PECA_B, 2L), new ItemPedidoPeca(PECA_A, 3L)));

        assertThat(resultado).isEqualTo(ResultadoEvento.PROCESSADO);
        List<MovimentarEstoqueCommand> comandos = comandosAplicados(2);
        assertThat(comandos).extracting(MovimentarEstoqueCommand::pecaUuid).containsExactly(PECA_A, PECA_B);
        assertThat(comandos).extracting(MovimentarEstoqueCommand::tipo)
                .containsOnly(TipoMovimentoEstoque.RESERVA);
        assertThat(comandos).extracting(MovimentarEstoqueCommand::origem)
                .containsOnly(OrigemMovimentoEstoque.EXTERNO);
        assertThat(comandos).extracting(MovimentarEstoqueCommand::referenciaUuid).containsOnly(OS);
        assertThat(comandos.get(0).idempotencyKey()).isEqualTo("os:%s:reserva:%s:%s".formatted(OS, ORCAMENTO, PECA_A));
        verify(requisicaoRepository, never()).save(any());
        verify(estoqueService).reavaliarMinimo(anyCollection());
        verify(processedEvents).registrar(EVENT_ID_RESERVA, OsEvent.RESERVA_PECAS_SOLICITADA);
    }

    @Test
    @DisplayName("RN-011: reserva sem saldo reserva mesmo assim e abre requisicao ORDEM_SERVICO pelo faltante")
    void reservaSemSaldoAbreRequisicao() {
        when(estoqueService.obterOuCriar(PECA_A)).thenReturn(estoque(PECA_A, 2, 1));
        when(requisicaoRepository.save(any(RequisicaoCompra.class))).thenAnswer(c -> c.getArgument(0));

        service.processar(reserva(new ItemPedidoPeca(PECA_A, 4L)));

        verify(estoqueService).aplicarMovimento(any(MovimentarEstoqueCommand.class));
        ArgumentCaptor<RequisicaoCompra> captor = ArgumentCaptor.forClass(RequisicaoCompra.class);
        verify(requisicaoRepository).save(captor.capture());
        RequisicaoCompra r = captor.getValue();
        assertThat(r.getMotivo()).isEqualTo(MotivoRequisicao.ORDEM_SERVICO);
        assertThat(r.getOsUuid()).isEqualTo(OS);
        assertThat(r.getItens()).hasSize(1);
        assertThat(r.getItens().get(0).getQuantidade()).isEqualTo(3L); // pediu 4, disponivel 1
    }

    @Test
    @DisplayName("itens repetidos da mesma peca sao consolidados antes de reservar")
    void consolidaItens() {
        when(estoqueService.obterOuCriar(PECA_A)).thenReturn(estoque(PECA_A, 10, 0));

        service.processar(reserva(new ItemPedidoPeca(PECA_A, 2L), new ItemPedidoPeca(PECA_A, 3L)));

        assertThat(comandosAplicados(1).get(0).quantidade()).isEqualTo(5L);
    }

    @Test
    @DisplayName("RN-043: peca inativa/inexistente recusa o pedido inteiro, publica ReservaPecasRecusada e nao reserva nada")
    void reservaRecusada() {
        when(catalogo.buscar(anyCollection())).thenReturn(new PecaCatalogResult(
                List.of(peca(PECA_A, true), peca(PECA_B, false)), List.of()));
        UUID ausente = UUID.fromString("33333333-3333-3333-3333-333333333333");

        var resultado = service.processar(reserva(
                new ItemPedidoPeca(PECA_A, 1L), new ItemPedidoPeca(PECA_B, 1L), new ItemPedidoPeca(ausente, 1L)));

        assertThat(resultado).isEqualTo(ResultadoEvento.RECUSADO);
        ArgumentCaptor<ReservaRecusadaEvent> captor = ArgumentCaptor.forClass(ReservaRecusadaEvent.class);
        verify(eventPublisher).publicarReservaRecusada(captor.capture());
        assertThat(captor.getValue().osUuid()).isEqualTo(OS);
        assertThat(captor.getValue().orcamentoUuid()).isEqualTo(ORCAMENTO);
        assertThat(captor.getValue().itens()).extracting(ReservaRecusadaEvent.ItemRecusado::motivo)
                .containsExactly(ReservaRecusadaEvent.MOTIVO_PECA_INATIVA, ReservaRecusadaEvent.MOTIVO_PECA_INEXISTENTE);
        verify(estoqueService, never()).aplicarMovimento(any());
        verify(requisicaoRepository, never()).save(any());
        verify(processedEvents).registrar(EVENT_ID_RESERVA, OsEvent.RESERVA_PECAS_SOLICITADA);
    }

    @Test
    @DisplayName("sem orcamentoUuid a chave da reserva usa o eventId")
    void chaveSemOrcamento() {
        when(estoqueService.obterOuCriar(PECA_A)).thenReturn(estoque(PECA_A, 10, 0));
        OsEvent base = reserva(new ItemPedidoPeca(PECA_A, 1L));
        OsEvent semOrcamento = new OsEvent(base.eventId(), base.eventType(), OS, base.occurredAt(), null,
                "COMPLEMENTAR", base.itens(), null, null);

        service.processar(semOrcamento);

        assertThat(comandosAplicados(1).get(0).idempotencyKey())
                .isEqualTo("os:%s:reserva:%s:%s".formatted(OS, base.eventId(), PECA_A));
    }

    @Test
    @DisplayName("reserva repetida (movimento idempotente) nao reabre requisicao")
    void reservaRepetidaNaoReabreRequisicao() {
        when(estoqueService.obterOuCriar(PECA_A)).thenReturn(estoque(PECA_A, 0, 0));
        when(estoqueService.aplicarMovimento(any(MovimentarEstoqueCommand.class)))
                .thenAnswer(call -> resultado(call.getArgument(0), true));

        service.processar(reserva(new ItemPedidoPeca(PECA_A, 4L)));

        verify(requisicaoRepository, never()).save(any());
    }

    @Test
    @DisplayName("reserva sem itens conclui sem movimentar")
    void reservaSemItens() {
        assertThat(service.processar(reserva())).isEqualTo(ResultadoEvento.PROCESSADO);
        verify(estoqueService, never()).aplicarMovimento(any());
    }

    @Test
    @DisplayName("item invalido (quantidade <= 0) responde 400 e nao registra o evento")
    void itemInvalido() {
        AppException ex = catchThrowableOfType(
                () -> service.processar(reserva(new ItemPedidoPeca(PECA_A, 0L))), AppException.class);

        assertThat(ex.getStatus()).isEqualTo(400);
        verify(processedEvents, never()).registrar(any(), any());
    }

    @Test
    @DisplayName("RN-036: OSFinalizada converte em CONSUMO apenas o reservado liquido da OS")
    void finalizadaConsome() {
        when(movimentoRepository.findByReferenciaUuid(OS)).thenReturn(List.of(
                mov(PECA_A, TipoMovimentoEstoque.RESERVA, 5, OrigemMovimentoEstoque.EXTERNO),
                mov(PECA_A, TipoMovimentoEstoque.LIBERACAO, 2, OrigemMovimentoEstoque.EXTERNO),
                mov(PECA_B, TipoMovimentoEstoque.RESERVA, 1, OrigemMovimentoEstoque.EXTERNO),
                mov(PECA_B, TipoMovimentoEstoque.CONSUMO, 1, OrigemMovimentoEstoque.EXTERNO),
                mov(PECA_B, TipoMovimentoEstoque.DEBITO, 9, OrigemMovimentoEstoque.AJUSTE)));
        OsEvent evento = evento(OsEvent.OS_FINALIZADA, null, null);

        assertThat(service.processar(evento)).isEqualTo(ResultadoEvento.PROCESSADO);

        List<MovimentarEstoqueCommand> comandos = comandosAplicados(1);
        assertThat(comandos.get(0).tipo()).isEqualTo(TipoMovimentoEstoque.CONSUMO);
        assertThat(comandos.get(0).pecaUuid()).isEqualTo(PECA_A);
        assertThat(comandos.get(0).quantidade()).isEqualTo(3L);
        assertThat(comandos.get(0).idempotencyKey())
                .isEqualTo("os:%s:consumo:%s:%s".formatted(OS, evento.eventId(), PECA_A));
    }

    @Test
    @DisplayName("RN-036/RN-004: OSCancelada libera o reservado e devolve o consumido como CREDITO EXTERNO")
    void canceladaLiberaEDevolve() {
        when(movimentoRepository.findByReferenciaUuid(OS)).thenReturn(List.of(
                mov(PECA_A, TipoMovimentoEstoque.RESERVA, 4, OrigemMovimentoEstoque.EXTERNO),
                mov(PECA_B, TipoMovimentoEstoque.RESERVA, 2, OrigemMovimentoEstoque.EXTERNO),
                mov(PECA_B, TipoMovimentoEstoque.CONSUMO, 2, OrigemMovimentoEstoque.EXTERNO)));

        service.processar(evento(OsEvent.OS_CANCELADA, null, null));

        List<MovimentarEstoqueCommand> comandos = comandosAplicados(2);
        assertThat(comandos.get(0).tipo()).isEqualTo(TipoMovimentoEstoque.LIBERACAO);
        assertThat(comandos.get(0).pecaUuid()).isEqualTo(PECA_A);
        assertThat(comandos.get(0).quantidade()).isEqualTo(4L);
        assertThat(comandos.get(1).tipo()).isEqualTo(TipoMovimentoEstoque.CREDITO);
        assertThat(comandos.get(1).pecaUuid()).isEqualTo(PECA_B);
        assertThat(comandos.get(1).origem()).isEqualTo(OrigemMovimentoEstoque.EXTERNO);
        assertThat(comandos.get(1).idempotencyKey()).isEqualTo("os:%s:devolucao:%s".formatted(OS, PECA_B));
    }

    @Test
    @DisplayName("OSCancelada repetida com tudo ja devolvido nao movimenta")
    void canceladaSemSaldoNaoMovimenta() {
        when(movimentoRepository.findByReferenciaUuid(OS)).thenReturn(List.of(
                mov(PECA_A, TipoMovimentoEstoque.RESERVA, 4, OrigemMovimentoEstoque.EXTERNO),
                mov(PECA_A, TipoMovimentoEstoque.LIBERACAO, 4, OrigemMovimentoEstoque.EXTERNO)));

        service.processar(evento(OsEvent.OS_CANCELADA, null, null));

        verify(estoqueService, never()).aplicarMovimento(any());
    }

    @Test
    @DisplayName("RN-014: OsTransitioned FINALIZADA->EM_EXECUCAO devolve o consumo e re-reserva")
    void desfazBaixa() {
        when(movimentoRepository.findByReferenciaUuid(OS)).thenReturn(List.of(
                mov(PECA_A, TipoMovimentoEstoque.RESERVA, 3, OrigemMovimentoEstoque.EXTERNO),
                mov(PECA_A, TipoMovimentoEstoque.CONSUMO, 3, OrigemMovimentoEstoque.EXTERNO)));
        OsEvent evento = evento(OsEvent.OS_TRANSITIONED, "FINALIZADA", "EM_EXECUCAO");

        assertThat(service.processar(evento)).isEqualTo(ResultadoEvento.PROCESSADO);

        List<MovimentarEstoqueCommand> comandos = comandosAplicados(2);
        assertThat(comandos).extracting(MovimentarEstoqueCommand::tipo)
                .containsExactly(TipoMovimentoEstoque.CREDITO, TipoMovimentoEstoque.RESERVA);
        assertThat(comandos).extracting(MovimentarEstoqueCommand::quantidade).containsOnly(3L);
        assertThat(comandos.get(0).idempotencyKey())
                .isEqualTo("os:%s:desfazer:%s:%s".formatted(OS, evento.eventId(), PECA_A));
        assertThat(comandos.get(1).idempotencyKey())
                .isEqualTo("os:%s:rereserva:%s:%s".formatted(OS, evento.eventId(), PECA_A));
    }

    @Test
    @DisplayName("OsTransitioned de outras transicoes (inclusive FINALIZADA->ENTREGUE) e ignorado")
    void transicoesIgnoradas() {
        assertThat(service.processar(evento(OsEvent.OS_TRANSITIONED, "FINALIZADA", "ENTREGUE")))
                .isEqualTo(ResultadoEvento.IGNORADO);
        assertThat(service.processar(evento(OsEvent.OS_TRANSITIONED, "EM_EXECUCAO", "FINALIZADA")))
                .isEqualTo(ResultadoEvento.IGNORADO);
        assertThat(service.processar(evento(OsEvent.OS_TRANSITIONED, null, null)))
                .isEqualTo(ResultadoEvento.IGNORADO);
        verifyNoInteractions(estoqueService);
        verify(processedEvents, never()).registrar(any(), any());
    }

    @Test
    @DisplayName("tipo de evento desconhecido e ignorado")
    void tipoDesconhecido() {
        assertThat(service.processar(evento("OutroEvento", null, null))).isEqualTo(ResultadoEvento.IGNORADO);
    }

    @Test
    @DisplayName("RN-047: evento ja processado e DUPLICADO e nao altera o estoque")
    void duplicado() {
        OsEvent evento = evento(OsEvent.OS_FINALIZADA, null, null);
        when(processedEvents.jaProcessado(evento.eventId())).thenReturn(true);

        assertThat(service.processar(evento)).isEqualTo(ResultadoEvento.DUPLICADO);

        verifyNoInteractions(estoqueService);
        verify(processedEvents, never()).registrar(any(), any());
    }

    @Test
    @DisplayName("evento sem eventId, tipo ou osUuid (ou nulo) responde 400")
    void eventoInvalido() {
        assertThat(catchThrowableOfType(() -> service.processar(null), AppException.class).getStatus())
                .isEqualTo(400);
        OsEvent semOs = new OsEvent(UUID.randomUUID(), OsEvent.OS_FINALIZADA, null, Instant.now(), null, null,
                List.of(), null, null);
        OsEvent semId = new OsEvent(null, OsEvent.OS_FINALIZADA, OS, Instant.now(), null, null,
                List.of(), null, null);
        OsEvent semTipo = new OsEvent(UUID.randomUUID(), " ", OS, Instant.now(), null, null,
                List.of(), null, null);
        for (OsEvent e : List.of(semOs, semId, semTipo)) {
            assertThat(catchThrowableOfType(() -> service.processar(e), AppException.class).getStatus())
                    .isEqualTo(400);
        }
    }

    @Test
    @DisplayName("falha no meio da reserva propaga o erro e nao registra o evento (a transacao desfaz tudo)")
    void falhaPropagaSemRegistrar() {
        when(estoqueService.obterOuCriar(any())).thenReturn(estoque(PECA_A, 10, 0));
        when(estoqueService.aplicarMovimento(any(MovimentarEstoqueCommand.class)))
                .thenThrow(new AppException(409, "conflito"));

        AppException ex = catchThrowableOfType(
                () -> service.processar(reserva(new ItemPedidoPeca(PECA_A, 1L))), AppException.class);

        assertThat(ex.getStatus()).isEqualTo(409);
        verify(processedEvents, never()).registrar(any(), any());
        verify(estoqueService, times(1)).aplicarMovimento(any());
    }

    // ------------------------------------------------------------------ apoio

    private static final UUID EVENT_ID_RESERVA = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");

    private static OsEvent reserva(ItemPedidoPeca... itens) {
        return new OsEvent(EVENT_ID_RESERVA, OsEvent.RESERVA_PECAS_SOLICITADA, OS, Instant.now(), ORCAMENTO,
                "INICIAL", List.of(itens), null, null);
    }

    private static OsEvent evento(String tipo, String anterior, String novo) {
        return new OsEvent(UUID.randomUUID(), tipo, OS, Instant.now(), null, null, List.of(), anterior, novo);
    }

    private List<MovimentarEstoqueCommand> comandosAplicados(int esperado) {
        ArgumentCaptor<MovimentarEstoqueCommand> captor = ArgumentCaptor.forClass(MovimentarEstoqueCommand.class);
        verify(estoqueService, times(esperado)).aplicarMovimento(captor.capture());
        return captor.getAllValues();
    }

    private static Estoque estoque(UUID peca, long saldo, long reservado) {
        return Estoque.reconstitute(UUID.randomUUID(), peca, saldo, reservado, null, 0, null, null);
    }

    private static PecaCatalogItem peca(UUID uuid, boolean ativa) {
        return new PecaCatalogItem(uuid, "COD-" + uuid.toString().substring(0, 4), "Peca", new BigDecimal("12.50"), ativa);
    }

    private static MovimentoEstoque mov(UUID peca, TipoMovimentoEstoque tipo, long quantidade, OrigemMovimentoEstoque origem) {
        return MovimentoEstoque.criar(peca, tipo, quantidade, 0, 0, origem, OS, "k-" + UUID.randomUUID());
    }

    private static MovimentoEstoqueResult resultado(MovimentarEstoqueCommand c, boolean idempotente) {
        return new MovimentoEstoqueResult(MovimentoEstoque.criar(
                c.pecaUuid(), c.tipo(), c.quantidade(), 0, 0, c.origem(), c.referenciaUuid(), c.idempotencyKey()),
                idempotente);
    }
}
