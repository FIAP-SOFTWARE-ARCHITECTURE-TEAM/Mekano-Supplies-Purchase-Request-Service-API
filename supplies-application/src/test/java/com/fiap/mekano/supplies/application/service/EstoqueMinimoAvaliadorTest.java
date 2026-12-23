package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.model.Estoque;
import com.fiap.mekano.supplies.domain.model.MotivoRequisicao;
import com.fiap.mekano.supplies.domain.model.RequisicaoCompra;
import com.fiap.mekano.supplies.domain.model.StatusRequisicao;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogResult;
import com.fiap.mekano.supplies.domain.port.out.RequisicaoCompraRepositoryPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EstoqueMinimoAvaliadorTest {

    private static final UUID PECA = UUID.fromString("55555555-5555-5555-5555-555555555555");

    @Mock
    RequisicaoCompraRepositoryPort requisicaoRepository;

    @Mock
    PecaCatalogoLotes catalogo;

    @Mock
    AberturaRequisicaoMinimo abertura;

    @InjectMocks
    EstoqueMinimoAvaliador avaliador;

    @Test
    @DisplayName("ADR-014: disponivel < minimo abre ESTOQUE_MINIMO com a quantidade faltante")
    void abreQuandoAbaixo() {
        when(requisicaoRepository.existePendenteEstoqueMinimo(PECA)).thenReturn(false);
        when(catalogo.buscar(List.of(PECA))).thenReturn(new PecaCatalogResult(List.of(peca(true)), List.of()));
        when(abertura.abrir(any(RequisicaoCompra.class))).thenAnswer(c -> c.getArgument(0));

        var aberta = avaliador.reavaliar(estoque(3, 0, 10L));

        assertThat(aberta).isPresent();
        RequisicaoCompra r = aberta.get();
        assertThat(r.getMotivo()).isEqualTo(MotivoRequisicao.ESTOQUE_MINIMO);
        assertThat(r.getStatus()).isEqualTo(StatusRequisicao.ABERTA);
        assertThat(r.getPecaUuid()).isEqualTo(PECA);
        assertThat(r.getItens()).hasSize(1);
        assertThat(r.getItens().get(0).getQuantidade()).isEqualTo(7L);
    }

    @Test
    @DisplayName("ADR-014: disponivel igual ao minimo ou minimo zero/ausente nao abre requisicao")
    void naoAbreSemQueda() {
        assertThat(avaliador.reavaliar(estoque(10, 0, 10L))).isEmpty();
        assertThat(avaliador.reavaliar(estoque(0, 0, 0L))).isEmpty();
        assertThat(avaliador.reavaliar(estoque(0, 0, null))).isEmpty();
        verifyNoInteractions(requisicaoRepository, catalogo, abertura);
    }

    @Test
    @DisplayName("nao abre segunda requisicao quando ja ha pendente (ABERTA ou ENVIADA); anterior nao pendente reabre")
    void naoDuplicaPendente() {
        when(requisicaoRepository.existePendenteEstoqueMinimo(PECA)).thenReturn(true);

        assertThat(avaliador.reavaliar(estoque(1, 0, 10L))).isEmpty();
        verify(abertura, never()).abrir(any());
    }

    @Test
    @DisplayName("reabre quando a requisicao anterior ja saiu de pendente (aprovada, recebida ou cancelada)")
    void reabreAposAnteriorNaoPendente() {
        when(requisicaoRepository.existePendenteEstoqueMinimo(PECA)).thenReturn(false);
        when(catalogo.buscar(List.of(PECA))).thenReturn(new PecaCatalogResult(List.of(peca(true)), List.of()));
        when(abertura.abrir(any(RequisicaoCompra.class))).thenAnswer(c -> c.getArgument(0));

        assertThat(avaliador.reavaliar(estoque(0, 0, 4L))).isPresent();
    }

    @Test
    @DisplayName("peca inativa ou inexistente no Registry: nao abre requisicao")
    void naoAbreParaPecaInativa() {
        when(requisicaoRepository.existePendenteEstoqueMinimo(PECA)).thenReturn(false);
        when(catalogo.buscar(List.of(PECA)))
                .thenReturn(new PecaCatalogResult(List.of(peca(false)), List.of()))
                .thenReturn(new PecaCatalogResult(List.of(), List.of(PECA)));

        assertThat(avaliador.reavaliar(estoque(0, 0, 4L))).isEmpty();
        assertThat(avaliador.reavaliar(estoque(0, 0, 4L))).isEmpty();
        verify(abertura, never()).abrir(any());
    }

    @Test
    @DisplayName("corrida: 409 do indice parcial e engolido (outra transacao ja abriu a pendente)")
    void engoleCorrida() {
        when(requisicaoRepository.existePendenteEstoqueMinimo(PECA)).thenReturn(false);
        when(catalogo.buscar(List.of(PECA))).thenReturn(new PecaCatalogResult(List.of(peca(true)), List.of()));
        when(abertura.abrir(any(RequisicaoCompra.class))).thenThrow(new AppException(409, "ja pendente"));

        assertThat(avaliador.reavaliar(estoque(0, 0, 4L))).isEmpty();
    }

    @Test
    @DisplayName("outros erros da abertura (ex.: 503 do Registry) sao propagados")
    void propagaOutrosErros() {
        when(requisicaoRepository.existePendenteEstoqueMinimo(PECA)).thenReturn(false);
        when(catalogo.buscar(List.of(PECA))).thenThrow(new AppException(503, "registry"));

        AppException ex = catchThrowableOfType(() -> avaliador.reavaliar(estoque(0, 0, 4L)), AppException.class);

        assertThat(ex.getStatus()).isEqualTo(503);
    }

    private static Estoque estoque(long saldo, long reservado, Long minimo) {
        return Estoque.reconstitute(UUID.randomUUID(), PECA, saldo, reservado, minimo, 0, null, null);
    }

    private static PecaCatalogItem peca(boolean ativa) {
        return new PecaCatalogItem(PECA, "PEA-001", "Filtro", new BigDecimal("10.00"), ativa);
    }
}
