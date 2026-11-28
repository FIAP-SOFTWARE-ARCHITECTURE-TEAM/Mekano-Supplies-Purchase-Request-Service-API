package com.fiap.mekano.supplies.infrastructure.repository;

import com.fiap.mekano.supplies.domain.model.MovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.OrigemMovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.TipoMovimentoEstoque;
import com.fiap.mekano.supplies.domain.port.out.MovimentoEstoqueRepositoryPort;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@QuarkusTest
@TestTransaction
@DisplayName("MovimentoEstoqueRepositoryImpl")
class MovimentoEstoqueRepositoryImplTest {

    private static final UUID PECA = UUID.fromString("55555555-5555-5555-5555-555555555555");

    @Inject
    MovimentoEstoqueRepositoryPort repository;

    @Test
    @DisplayName("salva e busca movimento por idempotencyKey")
    void salvaEBuscaPorIdempotency() {
        MovimentoEstoque salvo = repository.save(MovimentoEstoque.criar(
                PECA, TipoMovimentoEstoque.CREDITO, 5L, 5L, 0L,
                OrigemMovimentoEstoque.AJUSTE, null, "key-1"));

        assertThat(repository.findByIdempotencyKey("key-1")).isPresent()
                .get().satisfies(mov -> {
                    assertThat(mov.getId()).isEqualTo(salvo.getId());
                    assertThat(mov.getTipo()).isEqualTo(TipoMovimentoEstoque.CREDITO);
                    assertThat(mov.getQuantidade()).isEqualTo(5L);
                });
        assertThat(repository.findByIdempotencyKey("ausente")).isEmpty();
    }

    @Test
    @DisplayName("lista movimentos por referencia em ordem de persistencia")
    void listaPorReferencia() {
        UUID referencia = UUID.randomUUID();
        MovimentoEstoque primeiro = repository.save(MovimentoEstoque.criar(
                PECA, TipoMovimentoEstoque.CREDITO, 2L, 2L, 0L,
                OrigemMovimentoEstoque.NF_ENTRADA, referencia, "ref-1"));
        MovimentoEstoque segundo = repository.save(MovimentoEstoque.criar(
                PECA, TipoMovimentoEstoque.DEBITO, 1L, 1L, 0L,
                OrigemMovimentoEstoque.NF_ENTRADA_CANCELAMENTO, referencia, "ref-2"));

        assertThat(repository.findByReferenciaUuid(referencia))
                .extracting(MovimentoEstoque::getId)
                .containsExactly(primeiro.getId(), segundo.getId());
        assertThat(repository.findByReferenciaUuid(null)).isEmpty();
        assertThat(repository.findByReferenciaUuid(UUID.randomUUID())).isEmpty();
    }
}
