package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.model.Estoque;
import com.fiap.mekano.supplies.domain.model.MovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.OrigemMovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.TipoMovimentoEstoque;
import com.fiap.mekano.supplies.domain.port.in.MovimentarEstoqueCommand;
import com.fiap.mekano.supplies.domain.port.out.EstoqueRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.MovimentoEstoqueRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import com.fiap.mekano.supplies.domain.model.MotivoRequisicao;
import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EstoqueServiceTest {

    private static final UUID PECA_UUID = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final String KEY = "ajuste-001";

    @Mock
    EstoqueRepositoryPort estoqueRepository;

    @Mock
    MovimentoEstoqueRepositoryPort movimentoRepository;

    @Mock
    PecaCatalogoLotes catalogo;

    @Mock
    EstoqueMinimoAvaliador minimoAvaliador;

    @Mock
    RequisicaoCompraRepositoryPort requisicaoRepository;

    @InjectMocks
    EstoqueService service;

    @Test
    @DisplayName("registra movimento, atualiza saldo e reavalia o minimo (RN-038)")
    void movimentaEstoque() {
        prepararMovimento(Estoque.criar(PECA_UUID));

        var result = service.movimentar(command(10L));

        assertThat(result.idempotente()).isFalse();
        assertThat(result.movimento().getSaldoAtualApos()).isEqualTo(10);
        assertThat(result.movimento().getQuantidade()).isEqualTo(10);
        verify(catalogo).exigirAtiva(PECA_UUID);
        verify(estoqueRepository, org.mockito.Mockito.times(2)).findOrCreateAndLock(PECA_UUID);
        verify(estoqueRepository).save(any(Estoque.class));
        verify(movimentoRepository).save(any(MovimentoEstoque.class));
        verify(minimoAvaliador).reavaliar(any(Estoque.class));
    }

    @Test
    @DisplayName("aplicarMovimento nao consulta o Registry nem reavalia o minimo (o chamador reavalia no fim)")
    void aplicarMovimentoSemRegistry() {
        when(movimentoRepository.findByIdempotencyKey(KEY)).thenReturn(Optional.empty());
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID)).thenReturn(Estoque.criar(PECA_UUID));
        when(estoqueRepository.save(any(Estoque.class))).thenAnswer(call -> call.getArgument(0));
        when(movimentoRepository.save(any(MovimentoEstoque.class))).thenAnswer(call -> call.getArgument(0));

        service.aplicarMovimento(command(3L));

        verify(catalogo, never()).exigirAtiva(any());
        verify(minimoAvaliador, never()).reavaliar(any());
    }

    @Test
    @DisplayName("retorna movimento existente sem alterar saldo ao repetir idempotency key")
    void repeticaoIdempotente() {
        MovimentoEstoque existente = MovimentoEstoque.criar(
                PECA_UUID, TipoMovimentoEstoque.CREDITO, 10, 10, 0,
                OrigemMovimentoEstoque.AJUSTE, null, KEY);
        when(movimentoRepository.findByIdempotencyKey(KEY)).thenReturn(Optional.of(existente));

        var result = service.movimentar(command(10L));

        assertThat(result.idempotente()).isTrue();
        assertThat(result.movimento()).isEqualTo(existente);
        verify(estoqueRepository, never()).findOrCreateAndLock(any());
        verify(estoqueRepository, never()).save(any());
        verify(minimoAvaliador, never()).reavaliar(any());
    }

    @Test
    @DisplayName("conflita quando a mesma chave e reutilizada para outra operacao")
    void conflitoDeChave() {
        MovimentoEstoque existente = MovimentoEstoque.criar(
                PECA_UUID, TipoMovimentoEstoque.CREDITO, 10, 10, 0,
                OrigemMovimentoEstoque.AJUSTE, null, KEY);
        when(movimentoRepository.findByIdempotencyKey(KEY)).thenReturn(Optional.of(existente));

        AppException ex = catchThrowableOfType(
                () -> service.movimentar(new MovimentarEstoqueCommand(
                        PECA_UUID, TipoMovimentoEstoque.CREDITO, 5L,
                        OrigemMovimentoEstoque.AJUSTE, null, KEY)),
                AppException.class);

        assertThat(ex.getStatus()).isEqualTo(409);
        verify(estoqueRepository, never()).findOrCreateAndLock(any());
    }

    @Test
    @DisplayName("valida campos obrigatorios antes de consultar repositorios")
    void comandoInvalido() {
        AppException ex = catchThrowableOfType(
                () -> service.movimentar(null),
                AppException.class);

        assertThat(ex.getStatus()).isEqualTo(400);
        verify(movimentoRepository, never()).findByIdempotencyKey(any());
    }

    @Test
    @DisplayName("RN-043: peca inexistente ou inativa recusa o movimento antes de tocar no estoque")
    void movimentoRecusaPecaInativa() {
        when(catalogo.exigirAtiva(PECA_UUID)).thenThrow(new AppException(404, "inativa"));

        AppException ex = catchThrowableOfType(() -> service.movimentar(command(1L)), AppException.class);

        assertThat(ex.getStatus()).isEqualTo(404);
        verify(movimentoRepository, never()).save(any());
    }

    @Test
    @DisplayName("RN-043: consulta de saldo recusa peca inativa e exige UUID")
    void buscaValidaPeca() {
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID)).thenReturn(Estoque.criar(PECA_UUID));

        assertThat(service.buscar(PECA_UUID).getPecaUuid()).isEqualTo(PECA_UUID);
        verify(catalogo).exigirAtiva(PECA_UUID);
        assertThat(catchThrowableOfType(() -> service.buscar(null), AppException.class).getStatus())
                .isEqualTo(400);

        when(catalogo.exigirAtiva(PECA_UUID)).thenThrow(new AppException(404, "inativa"));
        assertThat(catchThrowableOfType(() -> service.buscar(PECA_UUID), AppException.class).getStatus())
                .isEqualTo(404);
    }

    @Test
    @DisplayName("obterOuCriar cria o estoque sem consultar o Registry")
    void obterOuCriar() {
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID)).thenReturn(Estoque.criar(PECA_UUID));

        assertThat(service.obterOuCriar(PECA_UUID)).isNotNull();
        verify(catalogo, never()).exigirAtiva(any());
    }

    @Test
    @DisplayName("RN-038: definir o minimo grava e reavalia na hora")
    void definirMinimoReavalia() {
        Estoque base = Estoque.reconstitute(UUID.randomUUID(), PECA_UUID, 4, 0, null, 0, null, null);
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID)).thenReturn(base);
        when(estoqueRepository.save(any(Estoque.class))).thenAnswer(call -> call.getArgument(0));

        Estoque atualizado = service.definirMinimo(PECA_UUID, 5L);

        assertThat(atualizado.getEstoqueMinimo()).isEqualTo(5L);
        verify(minimoAvaliador).reavaliar(atualizado);
    }

    @Test
    @DisplayName("ERR-012: minimo negativo ou nulo responde 400 sem consultar nada")
    void definirMinimoNegativo() {
        assertThat(catchThrowableOfType(() -> service.definirMinimo(PECA_UUID, -1L), AppException.class)
                .getStatus()).isEqualTo(400);
        assertThat(catchThrowableOfType(() -> service.definirMinimo(PECA_UUID, null), AppException.class)
                .getStatus()).isEqualTo(400);
        assertThat(catchThrowableOfType(() -> service.definirMinimo(null, 1L), AppException.class)
                .getStatus()).isEqualTo(400);
        verify(estoqueRepository, never()).save(any());
    }

    @Test
    @DisplayName("RN-037: baixa manual gera DEBITO de origem AJUSTE e diminui o saldo")
    void baixaManual() {
        prepararMovimento(Estoque.reconstitute(UUID.randomUUID(), PECA_UUID, 10, 0, null, 0, null, null));

        var result = service.baixaManual(PECA_UUID, 4L, "Peca danificada");

        assertThat(result.movimento().getTipo()).isEqualTo(TipoMovimentoEstoque.DEBITO);
        assertThat(result.movimento().getOrigem()).isEqualTo(OrigemMovimentoEstoque.AJUSTE);
        assertThat(result.movimento().getSaldoAtualApos()).isEqualTo(6);
        verify(minimoAvaliador).reavaliar(any(Estoque.class));
    }

    @Test
    @DisplayName("RN-037: baixa sem saldo responde 409 (ERR-062); quantidade ou motivo invalidos respondem 400")
    void baixaManualInvalida() {
        when(movimentoRepository.findByIdempotencyKey(any())).thenReturn(Optional.empty());
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID))
                .thenReturn(Estoque.reconstitute(UUID.randomUUID(), PECA_UUID, 2, 0, null, 0, null, null));

        assertThat(catchThrowableOfType(() -> service.baixaManual(PECA_UUID, 3L, "ajuste"), AppException.class)
                .getStatus()).isEqualTo(409);
        assertThat(catchThrowableOfType(() -> service.baixaManual(PECA_UUID, 0L, "ajuste"), AppException.class)
                .getStatus()).isEqualTo(400);
        assertThat(catchThrowableOfType(() -> service.baixaManual(PECA_UUID, null, "ajuste"), AppException.class)
                .getStatus()).isEqualTo(400);
        assertThat(catchThrowableOfType(() -> service.baixaManual(PECA_UUID, 1L, " "), AppException.class)
                .getStatus()).isEqualTo(400);
        assertThat(catchThrowableOfType(() -> service.baixaManual(null, 1L, "x"), AppException.class)
                .getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("reavaliarMinimo reavalia cada peca uma unica vez")
    void reavaliarMinimo() {
        Estoque estoque = Estoque.criar(PECA_UUID);
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID)).thenReturn(estoque);

        service.reavaliarMinimo(List.of(PECA_UUID, PECA_UUID));

        verify(minimoAvaliador, org.mockito.Mockito.times(1)).reavaliar(estoque);
    }

    @Test
    @DisplayName("normaliza paginacao ao listar abaixo do minimo")
    void listaAbaixoMinimoComPaginacaoNormalizada() {
        when(estoqueRepository.findAbaixoMinimo(0, 100)).thenReturn(List.of());
        when(estoqueRepository.countAbaixoMinimo()).thenReturn(0L);

        var page = service.listarAbaixoMinimo(-1, 200);

        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(100);
        assertThat(page.totalElements()).isZero();
        verify(estoqueRepository).findAbaixoMinimo(eq(0), eq(100));
    }

    @Test
    @DisplayName("listagem usa o tamanho padrao quando o tamanho e invalido")
    void tamanhoPadrao() {
        when(estoqueRepository.findAbaixoMinimo(2, 20)).thenReturn(List.of());
        when(estoqueRepository.countAbaixoMinimo()).thenReturn(0L);

        assertThat(service.listarAbaixoMinimo(2, 0).size()).isEqualTo(20);
    }


    private static final UUID OS_UUID = UUID.fromString("99999999-9999-9999-9999-999999999999");

    private MovimentarEstoqueCommand reserva(long quantidade, UUID referencia) {
        return new MovimentarEstoqueCommand(PECA_UUID, TipoMovimentoEstoque.RESERVA, quantidade,
                OrigemMovimentoEstoque.EXTERNO, referencia, KEY);
    }

    @Test
    @DisplayName("RN-011: RESERVA sem saldo e aceita, indica reservaPendente/faltante e abre requisicao ORDEM_SERVICO")
    void reservaSemSaldoAbreRequisicao() {
        prepararMovimento(Estoque.reconstitute(UUID.randomUUID(), PECA_UUID, 3, 0, null, 0, null, null));
        when(catalogo.exigirAtiva(PECA_UUID)).thenReturn(
                new PecaCatalogItem(PECA_UUID, "PEA-001", "Filtro", new BigDecimal("45.90"), true));

        var result = service.movimentar(reserva(10L, OS_UUID));

        assertThat(result.idempotente()).isFalse();
        assertThat(result.reservaPendente()).isTrue();
        assertThat(result.quantidadeFaltante()).isEqualTo(7L);
        ArgumentCaptor<RequisicaoCompra> captor = ArgumentCaptor.forClass(RequisicaoCompra.class);
        verify(requisicaoRepository).save(captor.capture());
        RequisicaoCompra aberta = captor.getValue();
        assertThat(aberta.getMotivo()).isEqualTo(MotivoRequisicao.ORDEM_SERVICO);
        assertThat(aberta.getOsUuid()).isEqualTo(OS_UUID);
        assertThat(aberta.getItens()).singleElement().satisfies(item -> {
            assertThat(item.getPecaUuid()).isEqualTo(PECA_UUID);
            assertThat(item.getQuantidade()).isEqualTo(7L);
        });
    }

    @Test
    @DisplayName("RESERVA com saldo suficiente nao fica pendente e nao abre requisicao")
    void reservaComSaldoNaoAbreRequisicao() {
        prepararMovimento(Estoque.reconstitute(UUID.randomUUID(), PECA_UUID, 10, 0, null, 0, null, null));
        when(catalogo.exigirAtiva(PECA_UUID)).thenReturn(
                new PecaCatalogItem(PECA_UUID, "PEA-001", "Filtro", new BigDecimal("45.90"), true));

        var result = service.movimentar(reserva(4L, OS_UUID));

        assertThat(result.reservaPendente()).isFalse();
        assertThat(result.quantidadeFaltante()).isZero();
        verify(requisicaoRepository, never()).save(any());
    }

    @Test
    @DisplayName("RESERVA sem saldo e sem referencia (OS) responde 400 e nao grava movimento")
    void reservaSemSaldoExigeReferencia() {
        when(catalogo.exigirAtiva(PECA_UUID)).thenReturn(
                new PecaCatalogItem(PECA_UUID, "PEA-001", "Filtro", new BigDecimal("45.90"), true));
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID)).thenReturn(Estoque.criar(PECA_UUID));

        AppException ex = catchThrowableOfType(() -> service.movimentar(reserva(2L, null)), AppException.class);

        assertThat(ex.getStatus()).isEqualTo(400);
        verify(movimentoRepository, never()).save(any());
        verify(requisicaoRepository, never()).save(any());
    }

    @Test
    @DisplayName("RESERVA repetida (idempotente) nao abre outra requisicao")
    void reservaRepetidaNaoReabreRequisicao() {
        MovimentoEstoque existente = MovimentoEstoque.criar(
                PECA_UUID, TipoMovimentoEstoque.RESERVA, 10, 3, 10,
                OrigemMovimentoEstoque.EXTERNO, OS_UUID, KEY);
        when(movimentoRepository.findByIdempotencyKey(KEY)).thenReturn(Optional.of(existente));
        when(catalogo.exigirAtiva(PECA_UUID)).thenReturn(
                new PecaCatalogItem(PECA_UUID, "PEA-001", "Filtro", new BigDecimal("45.90"), true));
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID)).thenReturn(
                Estoque.reconstitute(UUID.randomUUID(), PECA_UUID, 3, 10, null, 0, null, null));

        var result = service.movimentar(reserva(10L, OS_UUID));

        assertThat(result.idempotente()).isTrue();
        assertThat(result.reservaPendente()).isFalse();
        verify(requisicaoRepository, never()).save(any());
    }

    private void prepararMovimento(Estoque estoque) {
        when(movimentoRepository.findByIdempotencyKey(any())).thenReturn(Optional.empty());
        when(estoqueRepository.findOrCreateAndLock(PECA_UUID)).thenReturn(estoque);
        when(estoqueRepository.save(any(Estoque.class))).thenAnswer(call -> call.getArgument(0));
        when(movimentoRepository.save(any(MovimentoEstoque.class))).thenAnswer(call -> call.getArgument(0));
        when(catalogo.exigirAtiva(PECA_UUID)).thenReturn(
                new PecaCatalogItem(PECA_UUID, "PEA-1", "Filtro", BigDecimal.TEN, true));
    }

    private static MovimentarEstoqueCommand command(Long quantity) {
        return new MovimentarEstoqueCommand(
                PECA_UUID, TipoMovimentoEstoque.CREDITO, quantity,
                OrigemMovimentoEstoque.AJUSTE, null, KEY);
    }
}
