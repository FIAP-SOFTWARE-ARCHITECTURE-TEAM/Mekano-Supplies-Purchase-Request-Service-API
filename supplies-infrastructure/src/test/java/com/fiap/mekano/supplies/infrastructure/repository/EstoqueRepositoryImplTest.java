package com.fiap.mekano.supplies.infrastructure.repository;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.model.Estoque;
import com.fiap.mekano.supplies.domain.model.MovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.OrigemMovimentoEstoque;
import com.fiap.mekano.supplies.domain.model.TipoMovimentoEstoque;
import com.fiap.mekano.supplies.domain.port.out.EstoqueRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.MovimentoEstoqueRepositoryPort;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@QuarkusTest
@TestTransaction
@DisplayName("EstoqueRepositoryImpl")
class EstoqueRepositoryImplTest {

    private static final UUID PECA_A = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID PECA_B = UUID.fromString("66666666-6666-6666-6666-666666666666");

    @Inject
    EstoqueRepositoryPort repository;

    @Inject
    MovimentoEstoqueRepositoryPort movimentoRepository;

    @Test
    @DisplayName("findOrCreateAndLock cria estoque zerado e retorna o mesmo registro")
    void criaEReutilizaEstoque() {
        Estoque criado = repository.findOrCreateAndLock(PECA_A);
        Estoque reutilizado = repository.findOrCreateAndLock(PECA_A);

        assertThat(criado.getId()).isNotNull();
        assertThat(criado.getPecaUuid()).isEqualTo(PECA_A);
        assertThat(criado.getSaldoAtual()).isZero();
        assertThat(criado.getSaldoReservado()).isZero();
        assertThat(criado.getEstoqueMinimo()).isNull();
        assertThat(reutilizado.getId()).isEqualTo(criado.getId());
    }

    @Test
    @DisplayName("save atualiza saldos e minimo mantendo a mesma peca")
    void atualizaEstoque() {
        Estoque estoque = repository.findOrCreateAndLock(PECA_A);
        Estoque atualizado = Estoque.reconstitute(
                estoque.getId(), estoque.getPecaUuid(), 10, 2, 5L, 1, estoque.getCreatedAt(), null);

        Estoque salvo = repository.save(atualizado);
        Estoque consultado = repository.findByPecaUuid(PECA_A).orElseThrow();

        assertThat(salvo.getSaldoAtual()).isEqualTo(10);
        assertThat(salvo.getSaldoReservado()).isEqualTo(2);
        assertThat(salvo.getEstoqueMinimo()).isEqualTo(5L);
        assertThat(consultado.getSaldoAtual()).isEqualTo(10);
        assertThat(consultado.disponivel()).isEqualTo(8);
    }

    @Test
    @DisplayName("findAbaixoMinimo considera disponivel e so estritamente abaixo (ADR-014), ignora sem minimo, minimo zero, igual e suficientes")
    void listaAbaixoMinimo() {
        Estoque abaixo = repository.findOrCreateAndLock(PECA_A);
        repository.save(Estoque.reconstitute(
                abaixo.getId(), PECA_A, 5, 3, 3L, 0, abaixo.getCreatedAt(), null));

        Estoque semMinimo = repository.findOrCreateAndLock(PECA_B);
        repository.save(Estoque.reconstitute(
                semMinimo.getId(), PECA_B, 1, 0, null, 0, semMinimo.getCreatedAt(), null));

        UUID pecaSuficiente = UUID.fromString("77777777-7777-7777-7777-777777777777");
        Estoque suficiente = repository.findOrCreateAndLock(pecaSuficiente);
        repository.save(Estoque.reconstitute(
                suficiente.getId(), pecaSuficiente, 10, 2, 5L, 0, suficiente.getCreatedAt(), null));

        UUID pecaIgual = UUID.fromString("88888888-8888-8888-8888-888888888888");
        Estoque igual = repository.findOrCreateAndLock(pecaIgual);
        repository.save(Estoque.reconstitute(
                igual.getId(), pecaIgual, 5, 0, 5L, 0, igual.getCreatedAt(), null));
        UUID pecaMinimoZero = UUID.fromString("99999999-9999-9999-9999-999999999999");
        Estoque minimoZero = repository.findOrCreateAndLock(pecaMinimoZero);
        repository.save(Estoque.reconstitute(
                minimoZero.getId(), pecaMinimoZero, 0, 4, 0L, 0, minimoZero.getCreatedAt(), null));

        assertThat(repository.findAbaixoMinimo(0, 20))
                .extracting(Estoque::getPecaUuid)
                .containsExactly(PECA_A);
        assertThat(repository.countAbaixoMinimo()).isEqualTo(1);
    }

    @Test
    @DisplayName("save de movimento rejeita chave de idempotencia duplicada com 409")
    void rejeitaIdempotencyDuplicada() {
        UUID ref = UUID.randomUUID();
        MovimentoEstoque movimento = MovimentoEstoque.criar(
                PECA_A, TipoMovimentoEstoque.CREDITO, 1L, 1L, 0L,
                OrigemMovimentoEstoque.AJUSTE, ref, "dup-key");
        movimentoRepository.save(movimento);

        AppException ex = catchThrowableOfType(
                () -> movimentoRepository.save(MovimentoEstoque.criar(
                        PECA_A, TipoMovimentoEstoque.CREDITO, 1L, 2L, 0L,
                        OrigemMovimentoEstoque.AJUSTE, ref, "dup-key")),
                AppException.class);

        assertThat(ex.getStatus()).isEqualTo(409);
    }
}
