package com.fiap.mekano.supplies.infrastructure.postgres;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.model.ItemRequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.NfEntrada;
import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import com.fiap.mekano.supplies.domain.port.out.NfEntradaRepositoryPort;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import io.agroal.api.AgroalDataSource;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Indices unicos parciais da V12 contra PostgreSQL REAL (o H2 dos demais testes nao os cria):
 * RN-038-4 (uma requisicao ESTOQUE_MINIMO pendente por peca, 409 ERR-069) e RN-040-1
 * (uma NF ATIVA por requisicao, inclusive sob concorrencia).
 */
@QuarkusTest
@TestProfile(PostgresRealProfile.class)
@QuarkusTestResource(value = PostgresRealTestResource.class, restrictToAnnotatedClass = true)
@DisplayName("Indices parciais V12 (PostgreSQL real)")
class IndicesParciaisPostgresTest {

    @Inject
    RequisicaoCompraRepositoryPort requisicoes;

    @Inject
    NfEntradaRepositoryPort notas;

    @Inject
    AgroalDataSource dataSource;

    @Test
    @DisplayName("Flyway aplicou V1-V12 e os dois indices parciais existem com predicado WHERE")
    void migrationsEIndices() throws Exception {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            ResultSet versao = s.executeQuery(
                    "select max(version::int) from flyway_schema_history where success");
            versao.next();
            assertThat(versao.getInt(1)).isEqualTo(12);

            ResultSet indices = s.executeQuery(
                    "select indexname from pg_indexes where indexname in "
                            + "('ux_requisicoes_minimo_pendente', 'ux_nf_entradas_requisicao_ativa') "
                            + "and indexdef ilike '% where %'");
            List<String> nomes = new ArrayList<>();
            while (indices.next()) {
                nomes.add(indices.getString(1));
            }
            assertThat(nomes).containsExactlyInAnyOrder(
                    "ux_requisicoes_minimo_pendente", "ux_nf_entradas_requisicao_ativa");
        }
    }

    @Test
    @DisplayName("segunda requisicao ESTOQUE_MINIMO pendente da mesma peca vira 409 ERR-069")
    void minimoPendenteDuplicadoVira409() {
        UUID peca = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(() -> requisicoes.save(minimo(peca)));

        AppException erro = catchThrowableOfType(AppException.class,
                () -> QuarkusTransaction.requiringNew().run(() -> requisicoes.save(minimo(peca))));

        assertThat(erro).isNotNull();
        assertThat(erro.getStatus()).isEqualTo(409);
        assertThat(erro.getMessage()).contains(peca.toString());
    }

    @Test
    @DisplayName("peca diferente, requisicao ORDEM_SERVICO e requisicao ja encerrada nao colidem")
    void indiceParcialSoValeParaMinimoPendente() {
        UUID peca = UUID.randomUUID();
        RequisicaoCompra primeira = QuarkusTransaction.requiringNew().call(() -> requisicoes.save(minimo(peca)));

        // outra peca
        QuarkusTransaction.requiringNew().run(() -> requisicoes.save(minimo(UUID.randomUUID())));
        // ORDEM_SERVICO da mesma peca nao entra no indice
        QuarkusTransaction.requiringNew().run(() -> requisicoes.save(RequisicaoCompra.criarPorOrdemServico(
                List.of(item(peca)), UUID.randomUUID(), "OS")));
        // cancelada a primeira, uma nova ESTOQUE_MINIMO da mesma peca e permitida
        QuarkusTransaction.requiringNew().run(() -> requisicoes.save(primeira.cancelar()));
        QuarkusTransaction.requiringNew().run(() -> requisicoes.save(minimo(peca)));
    }

    @Test
    @DisplayName("segunda NF ATIVA da mesma requisicao vira 409; apos cancelar a primeira, nova NF e aceita")
    void nfAtivaDuplicadaVira409() {
        UUID requisicao = criarRequisicao();
        NfEntrada primeira = QuarkusTransaction.requiringNew().call(
                () -> notas.save(nf(requisicao, chave())));

        AppException erro = catchThrowableOfType(AppException.class,
                () -> QuarkusTransaction.requiringNew().run(() -> notas.save(nf(requisicao, chave()))));
        assertThat(erro).isNotNull();
        assertThat(erro.getStatus()).isEqualTo(409);

        QuarkusTransaction.requiringNew().run(() -> notas.save(primeira.cancelar("Erro de digitacao")));
        QuarkusTransaction.requiringNew().run(() -> notas.save(nf(requisicao, chave())));
        assertThat(notas.existeAtivaPorRequisicao(requisicao)).isTrue();
    }

    @Test
    @DisplayName("corrida: varias NFs simultaneas para a mesma requisicao, so uma fica ATIVA e as demais recebem 409")
    void corridaDaNfAtivaUnica() throws Exception {
        UUID requisicao = criarRequisicao();
        int concorrentes = 8;
        ExecutorService pool = Executors.newFixedThreadPool(concorrentes);
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Object>> futuros = new ArrayList<>();
        try {
            for (int i = 0; i < concorrentes; i++) {
                String chave = chave();
                Callable<Object> tarefa = () -> {
                    largada.await();
                    try {
                        return QuarkusTransaction.requiringNew().call(() -> notas.save(nf(requisicao, chave)));
                    } catch (AppException e) {
                        return e;
                    }
                };
                futuros.add(pool.submit(tarefa));
            }
            largada.countDown();

            int sucessos = 0;
            int conflitos = 0;
            for (Future<Object> futuro : futuros) {
                Object resultado = futuro.get();
                if (resultado instanceof NfEntrada) {
                    sucessos++;
                } else if (resultado instanceof AppException e && e.getStatus() == 409) {
                    conflitos++;
                }
            }
            assertThat(sucessos).isEqualTo(1);
            assertThat(conflitos).isEqualTo(concorrentes - 1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(notas.existeAtivaPorRequisicao(requisicao)).isTrue();
    }

    private UUID criarRequisicao() {
        return QuarkusTransaction.requiringNew()
                .call(() -> requisicoes.save(minimo(UUID.randomUUID())).getId());
    }

    private static RequisicaoCompra minimo(UUID peca) {
        return RequisicaoCompra.criar(List.of(item(peca)), "reposicao");
    }

    private static ItemRequisicaoCompra item(UUID peca) {
        return ItemRequisicaoCompra.criar(peca, "PEA-001", "Filtro de Oleo", 5L, new BigDecimal("45.90"));
    }

    private static NfEntrada nf(UUID requisicao, String chave) {
        return NfEntrada.criar(chave, new BigDecimal("100.00"), requisicao, "Auto Pecas Ltda");
    }

    private static String chave() {
        String digitos = UUID.randomUUID().toString().replaceAll("[^0-9]", "");
        StringBuilder sb = new StringBuilder(digitos);
        while (sb.length() < 44) {
            sb.append((int) (Math.random() * 10));
        }
        return sb.substring(0, 44);
    }
}
