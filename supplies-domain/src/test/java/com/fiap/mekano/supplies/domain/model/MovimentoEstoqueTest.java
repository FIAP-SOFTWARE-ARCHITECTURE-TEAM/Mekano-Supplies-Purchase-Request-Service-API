package com.fiap.mekano.supplies.domain.model;

import com.fiap.mekano.supplies.domain.exception.AppException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class MovimentoEstoqueTest {

    private static final UUID PECA = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID REF = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    @Test
    @DisplayName("cria movimento valido com todos os campos")
    void criaMovimentoValido() {
        MovimentoEstoque movimento = MovimentoEstoque.criar(
                PECA, TipoMovimentoEstoque.CREDITO, 10L, 10L, 0L,
                OrigemMovimentoEstoque.NF_ENTRADA, REF, "nf:1:peca:CREDITO");

        assertThat(movimento.getId()).isNotNull();
        assertThat(movimento.getPecaUuid()).isEqualTo(PECA);
        assertThat(movimento.getTipo()).isEqualTo(TipoMovimentoEstoque.CREDITO);
        assertThat(movimento.getQuantidade()).isEqualTo(10L);
        assertThat(movimento.getSaldoAtualApos()).isEqualTo(10L);
        assertThat(movimento.getSaldoReservadoApos()).isZero();
        assertThat(movimento.getOrigem()).isEqualTo(OrigemMovimentoEstoque.NF_ENTRADA);
        assertThat(movimento.getReferenciaUuid()).isEqualTo(REF);
        assertThat(movimento.getIdempotencyKey()).isEqualTo("nf:1:peca:CREDITO");
        assertThat(movimento.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("reconstitute preserva UUID e data de criacao")
    void reconstitutePreservaDados() {
        UUID id = UUID.randomUUID();
        LocalDateTime createdAt = LocalDateTime.of(2026, 11, 28, 10, 0);

        MovimentoEstoque movimento = MovimentoEstoque.reconstitute(
                id, PECA, TipoMovimentoEstoque.DEBITO, 5L, 3L, 1L,
                OrigemMovimentoEstoque.AJUSTE, null, "ajuste:1", createdAt);

        assertThat(movimento.getId()).isEqualTo(id);
        assertThat(movimento.getCreatedAt()).isEqualTo(createdAt);
        assertThat(movimento.getReferenciaUuid()).isNull();
    }

    @Test
    @DisplayName("rejeita campos obrigatorios e valores invalidos")
    void rejeitaInvalidos() {
        assertStatus(() -> MovimentoEstoque.criar(null, TipoMovimentoEstoque.CREDITO, 1L, 1L, 0L,
                OrigemMovimentoEstoque.AJUSTE, null, "k"), 400);
        assertStatus(() -> MovimentoEstoque.criar(PECA, null, 1L, 1L, 0L,
                OrigemMovimentoEstoque.AJUSTE, null, "k"), 400);
        assertStatus(() -> MovimentoEstoque.criar(PECA, TipoMovimentoEstoque.CREDITO, 0L, 1L, 0L,
                OrigemMovimentoEstoque.AJUSTE, null, "k"), 400);
        assertStatus(() -> MovimentoEstoque.criar(PECA, TipoMovimentoEstoque.CREDITO, 1L, -1L, 0L,
                OrigemMovimentoEstoque.AJUSTE, null, "k"), 400);
        assertStatus(() -> MovimentoEstoque.criar(PECA, TipoMovimentoEstoque.CREDITO, 1L, 1L, -1L,
                OrigemMovimentoEstoque.AJUSTE, null, "k"), 400);
        assertStatus(() -> MovimentoEstoque.criar(PECA, TipoMovimentoEstoque.CREDITO, 1L, 1L, 0L,
                null, null, "k"), 400);
        assertStatus(() -> MovimentoEstoque.criar(PECA, TipoMovimentoEstoque.CREDITO, 1L, 1L, 0L,
                OrigemMovimentoEstoque.AJUSTE, null, " "), 400);
        assertStatus(() -> MovimentoEstoque.reconstitute(null, PECA, TipoMovimentoEstoque.CREDITO, 1L, 1L, 0L,
                OrigemMovimentoEstoque.AJUSTE, null, "k", LocalDateTime.now()), 400);
    }

    private static void assertStatus(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, int status) {
        AppException ex = catchThrowableOfType(call, AppException.class);
        assertThat(ex.getStatus()).isEqualTo(status);
    }
}
