package com.fiap.mekano.supplies.rest.api.support;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;

/**
 * Gera em tempo de teste um par EdDSA (Ed25519) efemero: a chave PUBLICA vai para um arquivo em
 * {@code target/} e a privada fica so em memoria, para assinar tokens de teste. Nenhuma chave e versionada.
 */
public class JwtTestResource implements QuarkusTestResourceLifecycleManager {

    @Override
    public Map<String, String> start() {
        try {
            Path publica = Path.of("target", "test-jwt-public-key.pem").toAbsolutePath();
            Files.createDirectories(publica.getParent());
            String pem = "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(JwtTestKeys.publica().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n";
            Files.writeString(publica, pem);
            return Map.of("mp.jwt.verify.publickey.location", publica.toUri().toString());
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao preparar a chave publica de teste", e);
        }
    }

    @Override
    public void stop() {
        // nada a limpar: o arquivo fica em target/
    }
}
