package com.fiap.mekano.supplies.rest.api.support;

import io.quarkus.test.common.QuarkusTestResource;

/** Registra, para todos os testes do modulo, a chave publica EdDSA efemera. */
@QuarkusTestResource(JwtTestResource.class)
public class TestResources {
}
