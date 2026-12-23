package com.fiap.mekano.supplies.infrastructure.client.auth;

import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.core.HttpHeaders;

import java.io.IOException;

/** Acrescenta {@code Authorization: Bearer <token de servico>} nas chamadas ao Registry (A3). */
@Priority(Priorities.AUTHENTICATION)
public class RegistryServiceTokenFilter implements ClientRequestFilter {

    private final ServiceTokenProvider provider;

    @Inject
    public RegistryServiceTokenFilter(ServiceTokenProvider provider) {
        this.provider = provider;
    }

    @Override
    public void filter(ClientRequestContext context) throws IOException {
        provider.token().ifPresent(token ->
                context.getHeaders().putSingle(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }
}
