package com.fiap.mekano.supplies.infrastructure.client.auth;

import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Entrega o token de servico (RN-063) para chamadas ao Registry, com cache ate o {@code exp}
 * (menos uma folga de 30 s). Sem segredo configurado devolve vazio (dev/stub): nenhum login e tentado.
 */
@ApplicationScoped
public class ServiceTokenProvider {

    static final Duration FOLGA = Duration.ofSeconds(30);

    private final ServiceTokenFetcher fetcher;
    private final Clock clock;
    private final boolean habilitado;

    private String tokenAtual;
    private Instant validoAte = Instant.MIN;

    @Inject
    public ServiceTokenProvider(
            ServiceTokenFetcher fetcher,
            @ConfigProperty(name = "registry.auth.service-secret") Optional<String> segredo) {
        this(fetcher, Clock.systemUTC(), segredo.filter(s -> !s.isBlank()).isPresent());
    }

    ServiceTokenProvider(ServiceTokenFetcher fetcher, Clock clock, boolean habilitado) {
        this.fetcher = fetcher;
        this.clock = clock;
        this.habilitado = habilitado;
        if (!habilitado) {
            Log.warn("registry.auth.service-secret ausente: chamadas ao Registry seguem sem Authorization");
        }
    }

    public synchronized Optional<String> token() {
        if (!habilitado) {
            return Optional.empty();
        }
        Instant agora = clock.instant();
        if (tokenAtual == null || !agora.isBefore(validoAte)) {
            ServiceTokenFetcher.ServiceToken novo = fetcher.fetch();
            tokenAtual = novo.accessToken();
            validoAte = agora.plusSeconds(novo.expiresInSeconds()).minus(FOLGA);
        }
        return Optional.of(tokenAtual);
    }

    /** Descarta o token em cache (ex.: apos 401 do Registry). */
    public synchronized void invalidar() {
        tokenAtual = null;
        validoAte = Instant.MIN;
    }
}
