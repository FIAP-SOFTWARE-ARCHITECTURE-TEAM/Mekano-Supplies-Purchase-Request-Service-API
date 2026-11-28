package com.fiap.mekano.supplies.domain.model;

import com.fiap.mekano.supplies.domain.exception.AppException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class RequisicaoCompraTest {

    private static final UUID PECA_A = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID PECA_B = UUID.fromString("66666666-6666-6666-6666-666666666666");

    @Test
    @DisplayName("cria requisicao publica sempre ABERTA e com motivo ESTOQUE_MINIMO")
    void criaRequisicaoPublicaAberta() {
        RequisicaoCompra requisicao = RequisicaoCompra.criar(
                List.of(item(PECA_A), item(PECA_B)), "Reposicao de estoque");

        assertThat(requisicao.getId()).isNotNull();
        assertThat(requisicao.getStatus()).isEqualTo(StatusRequisicao.ABERTA);
        assertThat(requisicao.getMotivo()).isEqualTo(MotivoRequisicao.ESTOQUE_MINIMO);
        assertThat(requisicao.getObservacao()).isEqualTo("Reposicao de estoque");
        assertThat(requisicao.getItens()).hasSize(2);
        assertThat(requisicao.getItens().get(0).getPecaUuid()).isEqualTo(PECA_A);
        assertThat(requisicao.getItens().get(0).getQuantidade()).isEqualTo(5L);
        assertThat(requisicao.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("rejeita requisicao sem itens, nula, item com quantidade invalida e peca nula")
    void rejeitaItensInvalidos() {
        assertStatus(() -> RequisicaoCompra.criar(List.of(), null), 400);
        assertStatus(() -> RequisicaoCompra.criar(null, null), 400);
        assertStatus(() -> ItemRequisicaoCompra.criar(PECA_A, "C", "D", 0L, BigDecimal.ONE), 400);
        assertStatus(() -> ItemRequisicaoCompra.criar(PECA_A, "C", "D", -1L, BigDecimal.ONE), 400);
        assertStatus(() -> ItemRequisicaoCompra.criar(null, "C", "D", 1L, BigDecimal.ONE), 400);
    }

    @Test
    @DisplayName("rejeita peca duplicada na requisicao")
    void rejeitaPecaDuplicada() {
        AppException ex = catchThrowableOfType(
                () -> RequisicaoCompra.criar(List.of(item(PECA_A), item(PECA_A)), null),
                AppException.class);

        assertThat(ex.getStatus()).isEqualTo(400);
    }

    @Test
    @DisplayName("reconstitute preserva UUID, status, motivo e data")
    void reconstitutePreservaDados() {
        UUID id = UUID.randomUUID();
        var itens = List.of(item(PECA_A));
        LocalDateTime createdAt = LocalDateTime.of(2026, 11, 26, 10, 0);

        RequisicaoCompra requisicao = RequisicaoCompra.reconstitute(
                id, itens, StatusRequisicao.ENVIADA, MotivoRequisicao.ORDEM_SERVICO,
                "observacao", createdAt);

        assertThat(requisicao.getId()).isEqualTo(id);
        assertThat(requisicao.getStatus()).isEqualTo(StatusRequisicao.ENVIADA);
        assertThat(requisicao.getMotivo()).isEqualTo(MotivoRequisicao.ORDEM_SERVICO);
        assertThat(requisicao.getItens()).hasSize(1);
        assertThat(requisicao.getCreatedAt()).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("permite enviar e receber requisicao nas transicoes previstas")
    void enviaERecebe() {
        RequisicaoCompra aberta = RequisicaoCompra.criar(List.of(item(PECA_A)), null);

        RequisicaoCompra enviada = aberta.enviar();
        RequisicaoCompra recebida = enviada.receber();

        assertThat(aberta.getStatus()).isEqualTo(StatusRequisicao.ABERTA);
        assertThat(enviada.getStatus()).isEqualTo(StatusRequisicao.ENVIADA);
        assertThat(recebida.getStatus()).isEqualTo(StatusRequisicao.PRODUTO_RECEBIDO);
        assertThat(aberta.getStatus()).isEqualTo(StatusRequisicao.ABERTA);
        assertThat(enviada.getStatus()).isEqualTo(StatusRequisicao.ENVIADA);
        assertThat(recebida.getStatus()).isEqualTo(StatusRequisicao.PRODUTO_RECEBIDO);
        assertThat(recebida.getId()).isEqualTo(aberta.getId());
    }

    @Test
    @DisplayName("recebe requisicao COMPRA_APROVADA e rejeita transicoes invalidas")
    void recebeCompraAprovadaERejeitaInvalidas() {
        RequisicaoCompra aprovada = RequisicaoCompra.reconstitute(
                UUID.randomUUID(), List.of(item(PECA_A)), StatusRequisicao.COMPRA_APROVADA,
                MotivoRequisicao.ESTOQUE_MINIMO, null, LocalDateTime.now());
        RequisicaoCompra aberta = RequisicaoCompra.criar(List.of(item(PECA_A)), null);

        assertThat(aprovada.receber().getStatus()).isEqualTo(StatusRequisicao.PRODUTO_RECEBIDO);
        assertStatus(aberta::receber, 409);
        assertStatus(() -> aberta.enviar().enviar(), 409);
    }

    @Test
    @DisplayName("cancela requisicao aberta de estoque minimo mas bloqueia ordem de servico e status invalido")
    void cancelarRespeitaMotivoEStatus() {
        RequisicaoCompra aberta = RequisicaoCompra.criar(List.of(item(PECA_A)), null);
        RequisicaoCompra ordemServico = RequisicaoCompra.reconstitute(
                UUID.randomUUID(), List.of(item(PECA_A)), StatusRequisicao.ABERTA,
                MotivoRequisicao.ORDEM_SERVICO, null, LocalDateTime.now());
        RequisicaoCompra enviada = aberta.enviar();

        assertThat(aberta.cancelar().getStatus()).isEqualTo(StatusRequisicao.CANCELADA);
        assertStatus(ordemServico::cancelar, 409);
        assertStatus(enviada::cancelar, 409);
    }

    private static void assertStatus(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, int status) {
        AppException ex = catchThrowableOfType(call, AppException.class);
        assertThat(ex.getStatus()).isEqualTo(status);
    }

    private static ItemRequisicaoCompra item(UUID pecaUuid) {
        return ItemRequisicaoCompra.criar(
                pecaUuid, "PEA-001", "Filtro de Oleo", 5L, new BigDecimal("45.90"));
    }
}
