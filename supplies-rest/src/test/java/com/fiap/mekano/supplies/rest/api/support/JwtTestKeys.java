package com.fiap.mekano.supplies.rest.api.support;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;

/** Par EdDSA efemero e assinador de JWT para os testes de seguranca (RN-046). */
public final class JwtTestKeys {

    private static final KeyPair PAR = gerar();

    private JwtTestKeys() {
    }

    private static KeyPair gerar() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public static PublicKey publica() {
        return PAR.getPublic();
    }

    public static String token(String subject, List<String> grupos) {
        return token(subject, grupos, "mekano-api", Instant.now().plusSeconds(300));
    }

    public static String token(String subject, List<String> grupos, String issuer, Instant expiracao) {
        String cabecalho = "{\"alg\":\"EdDSA\",\"typ\":\"JWT\"}";
        String claims = "{\"iss\":\"%s\",\"aud\":\"mekano-api\",\"sub\":\"%s\",\"iat\":%d,\"exp\":%d,\"groups\":[%s]}"
                .formatted(issuer, subject, Instant.now().getEpochSecond(), expiracao.getEpochSecond(),
                        grupos.stream().map(g -> "\"" + g + "\"").collect(Collectors.joining(",")));
        String corpo = b64(cabecalho) + "." + b64(claims);
        try {
            Signature assinatura = Signature.getInstance("Ed25519");
            assinatura.initSign(PAR.getPrivate());
            assinatura.update(corpo.getBytes(StandardCharsets.US_ASCII));
            return corpo + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(assinatura.sign());
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao assinar o token de teste", e);
        }
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
}
