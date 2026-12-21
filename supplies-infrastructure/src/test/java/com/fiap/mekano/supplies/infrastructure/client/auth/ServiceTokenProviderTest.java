package com.fiap.mekano.supplies.infrastructure.client.auth;

import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("ServiceTokenProvider / RegistryServiceTokenFilter (fake, sem rede)")
class ServiceTokenProviderTest {

    /** Fake que conta chamadas e devolve tokens sequenciais com validade de 900 s. */
    static class FakeFetcher implements ServiceTokenFetcher {
        final List<String> emitidos = new ArrayList<>();

        @Override
        public ServiceToken fetch() {
            String token = "jwt-" + (emitidos.size() + 1);
            emitidos.add(token);
            return new ServiceToken(token, 900);
        }
    }

    static class RelogioMutavel extends Clock {
        Instant agora = Instant.parse("2026-01-01T00:00:00Z");

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return agora;
        }
    }

    @Test
    @DisplayName("reutiliza o token em cache ate perto do exp (900 s) e renova depois")
    void cacheAteExp() {
        FakeFetcher fetcher = new FakeFetcher();
        RelogioMutavel relogio = new RelogioMutavel();
        ServiceTokenProvider provider = new ServiceTokenProvider(fetcher, relogio, true);

        assertThat(provider.token()).contains("jwt-1");
        relogio.agora = relogio.agora.plusSeconds(800);
        assertThat(provider.token()).contains("jwt-1");
        assertThat(fetcher.emitidos).hasSize(1);

        // 900 s - folga de 30 s = 870 s: depois disso renova
        relogio.agora = relogio.agora.plusSeconds(70);
        assertThat(provider.token()).contains("jwt-2");
        assertThat(fetcher.emitidos).hasSize(2);
    }

    @Test
    @DisplayName("invalidar forca novo login")
    void invalidarForcaRenovacao() {
        FakeFetcher fetcher = new FakeFetcher();
        ServiceTokenProvider provider = new ServiceTokenProvider(fetcher, new RelogioMutavel(), true);

        provider.token();
        provider.invalidar();

        assertThat(provider.token()).contains("jwt-2");
    }

    @Test
    @DisplayName("sem segredo configurado nao tenta login e nao devolve token")
    void semSegredo() {
        FakeFetcher fetcher = new FakeFetcher();
        ServiceTokenProvider provider = new ServiceTokenProvider(fetcher, new RelogioMutavel(), false);

        assertThat(provider.token()).isEmpty();
        assertThat(fetcher.emitidos).isEmpty();
    }

    @Test
    @DisplayName("construtor CDI trata segredo em branco como desabilitado")
    void construtorCdi() {
        assertThat(new ServiceTokenProvider(new FakeFetcher(), java.util.Optional.of(" ")).token()).isEmpty();
        assertThat(new ServiceTokenProvider(new FakeFetcher(), java.util.Optional.empty()).token()).isEmpty();
        assertThat(new ServiceTokenProvider(new FakeFetcher(), java.util.Optional.of("segredo")).token()).contains("jwt-1");
    }

    @Test
    @DisplayName("filtro envia Authorization: Bearer com o token de servico")
    void filtroAcrescentaBearer() throws Exception {
        ServiceTokenProvider provider = new ServiceTokenProvider(new FakeFetcher(), new RelogioMutavel(), true);
        MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();
        ClientRequestContext contexto = mock(ClientRequestContext.class);
        when(contexto.getHeaders()).thenReturn(headers);

        new RegistryServiceTokenFilter(provider).filter(contexto);

        assertThat(headers.getFirst("Authorization")).isEqualTo("Bearer jwt-1");
    }

    @Test
    @DisplayName("filtro nao acrescenta cabecalho quando nao ha token")
    void filtroSemToken() throws Exception {
        ServiceTokenProvider provider = new ServiceTokenProvider(new FakeFetcher(), new RelogioMutavel(), false);
        MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();
        ClientRequestContext contexto = mock(ClientRequestContext.class);
        when(contexto.getHeaders()).thenReturn(headers);

        new RegistryServiceTokenFilter(provider).filter(contexto);

        assertThat(headers).isEmpty();
    }
}
