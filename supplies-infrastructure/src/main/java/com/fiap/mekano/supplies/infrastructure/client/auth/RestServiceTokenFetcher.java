package com.fiap.mekano.supplies.infrastructure.client.auth;

import com.fiap.mekano.supplies.domain.exception.AppException;
import com.fiap.mekano.supplies.domain.exception.Messages;
import com.fiap.mekano.supplies.infrastructure.client.dto.ServiceTokenRequest;
import com.fiap.mekano.supplies.infrastructure.client.dto.ServiceTokenResponse;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;

import java.util.Optional;

@ApplicationScoped
public class RestServiceTokenFetcher implements ServiceTokenFetcher {

    private static final long VALIDADE_PADRAO_SEGUNDOS = 900;

    private final AuthServiceRestClient client;
    private final String identificador;
    private final String segredo;

    public RestServiceTokenFetcher(
            @RestClient AuthServiceRestClient client,
            @ConfigProperty(name = "registry.auth.service-id", defaultValue = "supplies-purchase") String identificador,
            @ConfigProperty(name = "registry.auth.service-secret") Optional<String> segredo) {
        this.client = client;
        this.identificador = identificador;
        this.segredo = segredo.orElse("");
    }

    @Override
    public ServiceToken fetch() {
        try {
            ServiceTokenResponse resposta = client.autenticar(new ServiceTokenRequest(identificador, segredo));
            if (resposta == null || resposta.accessToken() == null || resposta.accessToken().isBlank()) {
                throw indisponivel(null);
            }
            long validade = resposta.expiresIn() == null || resposta.expiresIn() <= 0
                    ? VALIDADE_PADRAO_SEGUNDOS
                    : resposta.expiresIn();
            return new ServiceToken(resposta.accessToken(), validade);
        } catch (WebApplicationException | ProcessingException ex) {
            Log.warnf("Falha ao obter token de servico (%s): erro=%s", identificador, ex.getMessage());
            throw indisponivel(ex);
        }
    }

    private static AppException indisponivel(Throwable causa) {
        return new AppException(503, Messages.get("registry.indisponivel"), causa);
    }
}
