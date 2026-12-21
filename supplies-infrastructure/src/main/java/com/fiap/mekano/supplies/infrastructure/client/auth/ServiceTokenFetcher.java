package com.fiap.mekano.supplies.infrastructure.client.auth;

/** Obtem um token de servico novo na funcao de autenticacao. Substituivel por fake nos testes. */
public interface ServiceTokenFetcher {

    ServiceToken fetch();

    /** Token e validade em segundos (claim {@code exp}, 900 s no contrato). */
    record ServiceToken(String accessToken, long expiresInSeconds) {

        @Override
        public String toString() {
            return "ServiceToken[expiresInSeconds=" + expiresInSeconds + "]";
        }
    }
}
