package com.fiap.mekano.supplies.rest.api;

import com.fiap.mekano.supplies.domain.port.in.EstoqueServicePort;
import com.fiap.mekano.supplies.rest.api.dto.BaixaManualRequest;
import com.fiap.mekano.supplies.rest.api.dto.DefinirMinimoRequest;
import com.fiap.mekano.supplies.rest.api.dto.EstoqueResponse;
import com.fiap.mekano.supplies.rest.api.dto.MovimentoEstoqueResponse;
import com.fiap.mekano.supplies.rest.api.exception.ProblemDetail;
import com.fiap.mekano.supplies.rest.api.mapper.EstoqueDtoMapper;
import com.fiap.mekano.supplies.rest.api.security.Perfis;
import jakarta.annotation.security.RolesAllowed;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.UUID;

/** Gestao do estoque pelo almoxarife: estoque minimo (RN-038) e baixa manual (RN-037). */
@Path("/estoque")
@RequestScoped
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Estoque", description = "Estoque minimo e baixa manual de pecas")
public class EstoqueGestaoResource {

    private final EstoqueServicePort service;
    private final EstoqueDtoMapper mapper;

    @Inject
    public EstoqueGestaoResource(EstoqueServicePort service, EstoqueDtoMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @PUT
    @Path("/{pecaUuid}/minimo")
    @RolesAllowed({Perfis.ALMOXARIFE, Perfis.ADMINISTRADOR})
    @Operation(summary = "Definir ou alterar o estoque minimo",
            description = "Reavalia na hora; abre requisicao ESTOQUE_MINIMO se disponivel < minimo (minimo > 0) "
                    + "e nao houver requisicao pendente para a peca.")
    @APIResponse(responseCode = "200", description = "Estoque minimo atualizado",
            content = @Content(mediaType = MediaType.APPLICATION_JSON,
                    schema = @Schema(implementation = EstoqueResponse.class)))
    @APIResponse(responseCode = "400", description = "Estoque minimo negativo (ERR-012)",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    @APIResponse(responseCode = "404", description = "Peca inexistente ou inativa (ERR-033)",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    public EstoqueResponse definirMinimo(@PathParam("pecaUuid") UUID pecaUuid,
                                         @Valid DefinirMinimoRequest request) {
        return mapper.toResponse(service.definirMinimo(pecaUuid, request.getEstoqueMinimo()));
    }

    // RN-037: baixa manual so do almoxarife; o administrador NAO herda (ERR-073).
    @POST
    @Path("/{pecaUuid}/baixas")
    @RolesAllowed(Perfis.ALMOXARIFE)
    @Operation(summary = "Baixa manual de estoque",
            description = "Gera movimento DEBITO com origem AJUSTE. Exclusivo do almoxarife.")
    @APIResponse(responseCode = "201", description = "Baixa aplicada",
            content = @Content(mediaType = MediaType.APPLICATION_JSON,
                    schema = @Schema(implementation = MovimentoEstoqueResponse.class)))
    @APIResponse(responseCode = "400", description = "Quantidade ou motivo invalidos (ERR-013)",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    @APIResponse(responseCode = "403", description = "Somente o almoxarife (ERR-073)",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    @APIResponse(responseCode = "404", description = "Peca inexistente ou inativa (ERR-033)",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    @APIResponse(responseCode = "409", description = "Estoque insuficiente (ERR-062)",
            content = @Content(mediaType = "application/problem+json",
                    schema = @Schema(implementation = ProblemDetail.class)))
    public Response baixar(@PathParam("pecaUuid") UUID pecaUuid, @Valid BaixaManualRequest request) {
        var resultado = service.baixaManual(pecaUuid, request.getQuantidade(), request.getMotivo());
        return Response.status(201).entity(mapper.toMovementResponse(resultado)).build();
    }
}
