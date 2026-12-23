package com.fiap.mekano.supplies.application.service;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogPort;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PecaCatalogoLotesTest {

    @Mock
    PecaCatalogPort port;

    @InjectMocks
    PecaCatalogoLotes lotes;

    @Test
    @DisplayName("divide a consulta em lotes de no maximo 100 UUIDs e junta os resultados")
    void dividePorLotes() {
        List<UUID> uuids = IntStream.range(0, 250).mapToObj(i -> UUID.randomUUID()).toList();
        when(port.buscarPorUuids(anyCollection())).thenReturn(new PecaCatalogResult(List.of(), List.of()));

        lotes.buscar(uuids);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<UUID>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(port, times(3)).buscarPorUuids(captor.capture());
        assertThat(captor.getAllValues()).extracting(Collection::size).containsExactly(100, 100, 50);
    }

    @Test
    @DisplayName("remove UUIDs repetidos antes de consultar")
    void removeDuplicados() {
        UUID id = UUID.randomUUID();
        when(port.buscarPorUuids(anyCollection())).thenReturn(new PecaCatalogResult(List.of(), List.of(id)));

        var resultado = lotes.buscar(List.of(id, id, id));

        assertThat(resultado.naoEncontradas()).containsExactly(id);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<UUID>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(port).buscarPorUuids(captor.capture());
        assertThat(captor.getValue()).hasSize(1);
    }

    @Test
    @DisplayName("Registry indisponivel (resposta nula) responde 503")
    void registryIndisponivel() {
        when(port.buscarPorUuids(anyCollection())).thenReturn(null);

        AppException ex = catchThrowableOfType(() -> lotes.buscar(List.of(UUID.randomUUID())), AppException.class);

        assertThat(ex.getStatus()).isEqualTo(503);
    }

    @Test
    @DisplayName("exigirAtiva devolve a peca ativa e responde 404 para inativa ou inexistente (ERR-033)")
    void exigirAtiva() {
        UUID ativa = UUID.randomUUID();
        UUID inativa = UUID.randomUUID();
        UUID ausente = UUID.randomUUID();
        when(port.buscarPorUuids(List.of(ativa))).thenReturn(new PecaCatalogResult(
                List.of(new PecaCatalogItem(ativa, "A", "Ativa", BigDecimal.ONE, true)), List.of()));
        when(port.buscarPorUuids(List.of(inativa))).thenReturn(new PecaCatalogResult(
                List.of(new PecaCatalogItem(inativa, "I", "Inativa", BigDecimal.ONE, false)), List.of()));
        when(port.buscarPorUuids(List.of(ausente))).thenReturn(new PecaCatalogResult(List.of(), List.of(ausente)));

        assertThat(lotes.exigirAtiva(ativa).codigo()).isEqualTo("A");
        assertThat(catchThrowableOfType(() -> lotes.exigirAtiva(inativa), AppException.class).getStatus())
                .isEqualTo(404);
        assertThat(catchThrowableOfType(() -> lotes.exigirAtiva(ausente), AppException.class).getStatus())
                .isEqualTo(404);
    }
}
