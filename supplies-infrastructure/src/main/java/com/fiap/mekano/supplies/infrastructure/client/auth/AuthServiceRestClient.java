package com.fiap.mekano.supplies.infrastructure.client.auth;

import com.fiap.mekano.supplies.infrastructure.client.dto.ServiceTokenRequest;
import com.fiap.mekano.supplies.infrastructure.client.dto.ServiceTokenResponse;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

/** Login de servico da funcao de autenticacao do Mekano-Serverless (RN-063). */
@RegisterRestClient(configKey = "auth-api")
@Path("/auth/token/servico")
public interface AuthServiceRestClient {

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    ServiceTokenResponse autenticar(ServiceTokenRequest request);
}
