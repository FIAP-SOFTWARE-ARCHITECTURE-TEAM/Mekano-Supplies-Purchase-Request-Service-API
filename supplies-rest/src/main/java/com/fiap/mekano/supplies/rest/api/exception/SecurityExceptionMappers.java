package com.fiap.mekano.supplies.rest.api.exception;

import com.fiap.mekano.supplies.domain.exception.Messages;
import io.quarkus.security.AuthenticationFailedException;
import io.quarkus.security.ForbiddenException;
import io.quarkus.security.UnauthorizedException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

/**
 * Respostas 401 (ERR-070) e 403 (ERR-071, ERR-072, ERR-073) em {@code application/problem+json}.
 */
public final class SecurityExceptionMappers {

    private static final String PROBLEM_JSON = "application/problem+json";

    private SecurityExceptionMappers() {
    }

    static Response build(int status, String detail, UriInfo uriInfo) {
        String instance = uriInfo != null ? uriInfo.getRequestUri().toString() : null;
        return Response.status(status)
                .entity(ProblemDetail.of(status, detail, instance))
                .type(PROBLEM_JSON)
                .build();
    }

    @Provider
    public static class Unauthorized implements ExceptionMapper<UnauthorizedException> {
        @Context
        UriInfo uriInfo;

        @Override
        public Response toResponse(UnauthorizedException exception) {
            return build(401, Messages.get("auth.token.invalido"), uriInfo);
        }
    }

    @Provider
    public static class AuthenticationFailed implements ExceptionMapper<AuthenticationFailedException> {
        @Context
        UriInfo uriInfo;

        @Override
        public Response toResponse(AuthenticationFailedException exception) {
            return build(401, Messages.get("auth.token.invalido"), uriInfo);
        }
    }

    @Provider
    public static class Forbidden implements ExceptionMapper<ForbiddenException> {
        @Context
        UriInfo uriInfo;

        @Override
        public Response toResponse(ForbiddenException exception) {
            return build(403, detalhe(uriInfo != null ? uriInfo.getPath() : ""), uriInfo);
        }
    }

    /** ERR-072 (aprovar), ERR-073 (baixa manual) ou ERR-071 (demais endpoints). */
    static String detalhe(String path) {
        if (path.endsWith("/aprovar")) {
            return Messages.get("auth.perfil.aprovar");
        }
        if (path.endsWith("/baixas") || path.endsWith("/internal/estoque/movimentos")) {
            return Messages.get("auth.perfil.baixa");
        }
        return Messages.get("auth.perfil.generico");
    }
}
