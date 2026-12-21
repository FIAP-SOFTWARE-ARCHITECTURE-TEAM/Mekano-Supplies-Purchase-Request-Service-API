package com.fiap.mekano.supplies.infrastructure.client.dto;

/** Corpo de {@code POST /auth/token/servico}. O segredo nunca e logado. */
public record ServiceTokenRequest(String identificador, String segredo) {

    @Override
    public String toString() {
        return "ServiceTokenRequest[identificador=" + identificador + ", segredo=***]";
    }
}
