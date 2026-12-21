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
    @DisplayName("enviar leva ABERTA a ENVIADA, que nao pode ser recebida sem aprovacao (RN-044)")
    void enviaMasNaoRecebeSemAprovacao() {
        RequisicaoCompra aberta = RequisicaoCompra.criar(List.of(item(PECA_A)), null);

        RequisicaoCompra enviada = aberta.enviar();

        assertThat(aberta.getStatus()).isEqualTo(StatusRequisicao.ABERTA);
        assertThat(enviada.getStatus()).isEqualTo(StatusRequisicao.ENVIADA);
        assertThat(enviada.getId()).isEqualTo(aberta.getId());
        assertStatus(enviada::receber, 409);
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

    @Test
    @DisplayName("RN-045: aceita 100 itens e recusa 101 com 400")
    void limiteDe100Itens() {
        assertThat(RequisicaoCompra.criar(itens(100), null).getItens()).hasSize(100);

        AppException ex = catchThrowableOfType(
                () -> RequisicaoCompra.criar(itens(101), null), AppException.class);

        assertThat(ex.getStatus()).isEqualTo(400);
        assertThat(ex.getMessage()).contains("no máximo 100 itens");
    }

    @Test
    @DisplayName("RN-060: aprova pendente (ABERTA ou ENVIADA) registrando quem e quando")
    void aprovaPendente() {
        RequisicaoCompra aberta = RequisicaoCompra.criar(List.of(item(PECA_A)), null);

        RequisicaoCompra aprovadaDaAberta = aberta.aprovar("admin-1");
        RequisicaoCompra aprovadaDaEnviada = aberta.enviar().aprovar(" admin-2 ");

        assertThat(aberta.pendente()).isTrue();
        assertThat(aprovadaDaAberta.getStatus()).isEqualTo(StatusRequisicao.COMPRA_APROVADA);
        assertThat(aprovadaDaAberta.getAprovadoPor()).isEqualTo("admin-1");
        assertThat(aprovadaDaAberta.getAprovadoEm()).isNotNull();
        assertThat(aprovadaDaAberta.pendente()).isFalse();
        assertThat(aprovadaDaEnviada.getAprovadoPor()).isEqualTo("admin-2");
        assertThat(aprovadaDaAberta.receber().getAprovadoPor()).isEqualTo("admin-1");
    }

    @Test
    @DisplayName("RN-060: aprovar fora de pendente responde 409 e aprovador vazio responde 400")
    void aprovarInvalido() {
        RequisicaoCompra aprovada = RequisicaoCompra.criar(List.of(item(PECA_A)), null).aprovar("admin");
        RequisicaoCompra cancelada = RequisicaoCompra.criar(List.of(item(PECA_A)), null).cancelar();
        RequisicaoCompra aberta = RequisicaoCompra.criar(List.of(item(PECA_A)), null);

        assertStatus(() -> aprovada.aprovar("admin"), 409);
        assertStatus(() -> aprovada.receber().aprovar("admin"), 409);
        assertStatus(() -> cancelada.aprovar("admin"), 409);
        assertStatus(() -> aberta.aprovar(" "), 400);
        assertStatus(() -> aberta.aprovar(null), 400);
    }

    @Test
    @DisplayName("CR-005: so a requisicao ESTOQUE_MINIMO de uma peca guarda PECA_UUID")
    void pecaUuidSoComUmItem() {
        assertThat(RequisicaoCompra.criar(List.of(item(PECA_A)), null).getPecaUuid()).isEqualTo(PECA_A);
        assertThat(RequisicaoCompra.criar(List.of(item(PECA_A), item(PECA_B)), null).getPecaUuid()).isNull();
        assertThat(RequisicaoCompra.criarPorEstoqueMinimo(item(PECA_B), "auto").getPecaUuid()).isEqualTo(PECA_B);
        assertStatus(() -> RequisicaoCompra.criarPorEstoqueMinimo(null, "auto"), 400);
    }

    @Test
    @DisplayName("RN-011: requisicao ORDEM_SERVICO nasce ABERTA com OS_UUID e nao e cancelavel")
    void criaPorOrdemServico() {
        UUID osUuid = UUID.randomUUID();

        RequisicaoCompra requisicao = RequisicaoCompra.criarPorOrdemServico(
                List.of(item(PECA_A)), osUuid, "Reserva sem saldo");

        assertThat(requisicao.getMotivo()).isEqualTo(MotivoRequisicao.ORDEM_SERVICO);
        assertThat(requisicao.getStatus()).isEqualTo(StatusRequisicao.ABERTA);
        assertThat(requisicao.getOsUuid()).isEqualTo(osUuid);
        assertThat(requisicao.getPecaUuid()).isNull();
        assertThat(requisicao.pendente()).isTrue();
        assertStatus(requisicao::cancelar, 409);
        assertStatus(() -> RequisicaoCompra.criarPorOrdemServico(List.of(item(PECA_A)), null, null), 400);
    }

    @Test
    @DisplayName("reconstitute completo preserva OS, peca e aprovacao")
    void reconstituteCompleto() {
        UUID os = UUID.randomUUID();
        LocalDateTime em = LocalDateTime.of(2026, 12, 1, 9, 0);

        RequisicaoCompra r = RequisicaoCompra.reconstitute(UUID.randomUUID(), List.of(item(PECA_A)),
                StatusRequisicao.COMPRA_APROVADA, MotivoRequisicao.ORDEM_SERVICO, null, os, PECA_A, "adm", em,
                em);

        assertThat(r.getOsUuid()).isEqualTo(os);
        assertThat(r.getPecaUuid()).isEqualTo(PECA_A);
        assertThat(r.getAprovadoPor()).isEqualTo("adm");
        assertThat(r.getAprovadoEm()).isEqualTo(em);
    }

    private static List<ItemRequisicaoCompra> itens(int quantidade) {
        return java.util.stream.IntStream.range(0, quantidade)
                .mapToObj(i -> item(UUID.randomUUID()))
                .toList();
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
