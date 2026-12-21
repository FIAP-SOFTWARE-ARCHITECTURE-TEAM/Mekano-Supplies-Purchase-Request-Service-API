package com.fiap.mekano.supplies.rest.api;

import com.fiap.mekano.supplies.domain.port.out.PecaCatalogItem;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogPort;
import com.fiap.mekano.supplies.domain.port.out.PecaCatalogResult;
import com.fiap.mekano.supplies.rest.api.support.JwtTestKeys;
import io.agroal.api.AgroalDataSource;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.when;

/**
 * Autorizacao com JWT EdDSA REAL (RN-046, SECURITY.md): token assinado em tempo de teste, validado pela
 * chave publica efemera. Cobre 401 e as matrizes de perfil, inclusive os endpoints exclusivos (RN-037, RN-060).
 */
@QuarkusTest
@DisplayName("Seguranca (JWT EdDSA)")
class SecurityResourceTest {

    private static final String BASE = "/api/v4";
    private static final UUID PECA = UUID.fromString("55555555-5555-5555-5555-555555555555");

    @InjectMock
    PecaCatalogPort pecaCatalog;

    @Inject
    AgroalDataSource dataSource;

    @BeforeEach
    void preparar() throws Exception {
        try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
            s.executeUpdate("delete from movimentos_estoque");
            s.executeUpdate("delete from estoque");
            s.executeUpdate("delete from itens_requisicao_compra");
            s.executeUpdate("delete from requisicoes_compra");
        }
        when(pecaCatalog.buscarPorUuids(anyCollection())).thenAnswer(inv -> {
            Collection<UUID> uuids = inv.getArgument(0);
            return new PecaCatalogResult(uuids.stream()
                    .map(u -> new PecaCatalogItem(u, "PEA-001", "Filtro", new BigDecimal("45.90"), true))
                    .toList(), List.of());
        });
    }

    private static RequestSpecification como(String sub, String... grupos) {
        return given().header("Authorization", "Bearer " + JwtTestKeys.token(sub, List.of(grupos)));
    }

    @Test
    @DisplayName("sem token: 401 em problem+json (ERR-070)")
    void semToken() {
        given().when().get(BASE + "/requisicoes-compra").then().statusCode(401)
                .contentType(containsString("application/problem+json"))
                .body("status", equalTo(401));
    }

    @Test
    @DisplayName("token assinado por outra chave, expirado ou de outro emissor: 401")
    void tokenInvalido() {
        String expirado = JwtTestKeys.token("x", List.of("almoxarife"), "mekano-api", Instant.now().minusSeconds(60));
        String outroEmissor = JwtTestKeys.token("x", List.of("almoxarife"), "outro", Instant.now().plusSeconds(60));
        String adulterado = JwtTestKeys.token("x", List.of("almoxarife")) + "x";

        for (String token : List.of(expirado, outroEmissor, adulterado, "lixo")) {
            given().header("Authorization", "Bearer " + token)
                    .when().get(BASE + "/requisicoes-compra").then().statusCode(401);
        }
    }

    @Test
    @DisplayName("perfil sem permissao: 403 (ERR-071)")
    void perfilSemPermissao() {
        como("mec", "mecanico").when().get(BASE + "/requisicoes-compra").then().statusCode(403)
                .contentType(containsString("application/problem+json"))
                .body("status", equalTo(403));
        como("cli", "cliente").when().get(BASE + "/nf-entrada").then().statusCode(403);
        como("rec", "recepcionista").when().get(BASE + "/internal/estoque/" + PECA).then().statusCode(403);
    }

    @Test
    @DisplayName("almoxarife e administrador acessam requisicoes e NF (administrador herda o almoxarife)")
    void almoxarifeEAdministradorAcessam() {
        como("a", "almoxarife").when().get(BASE + "/requisicoes-compra").then().statusCode(200);
        como("b", "administrador").when().get(BASE + "/requisicoes-compra").then().statusCode(200);
        como("a", "almoxarife").when().get(BASE + "/nf-entrada").then().statusCode(200);
        como("b", "administrador").when().get(BASE + "/nf-entrada").then().statusCode(200);
        como("b", "administrador").when().get(BASE + "/internal/estoque/" + PECA).then().statusCode(200);
    }

    @Test
    @DisplayName("RN-060: so o administrador aprova; almoxarife recebe 403 (ERR-072)")
    void somenteAdministradorAprova() {
        String uuid = como("a", "almoxarife").contentType(ContentType.JSON)
                .body("{\"itens\":[{\"pecaUuid\":\"%s\",\"quantidade\":3}]}".formatted(PECA))
                .when().post(BASE + "/requisicoes-compra").then().statusCode(201).extract().path("uuid");

        como("a", "almoxarife").when().post(BASE + "/requisicoes-compra/" + uuid + "/aprovar")
                .then().statusCode(403).contentType(containsString("application/problem+json"))
                .body("detail", containsString("administrador"));

        como("adm-7", "administrador").when().post(BASE + "/requisicoes-compra/" + uuid + "/aprovar")
                .then().statusCode(200).body("status", equalTo("COMPRA_APROVADA"))
                .body("aprovadoPor", equalTo("adm-7"));

        como("adm-7", "administrador").when().post(BASE + "/requisicoes-compra/" + uuid + "/aprovar")
                .then().statusCode(409);
    }

    @Test
    @DisplayName("RN-037: so o almoxarife da baixa manual; administrador recebe 403 (ERR-073)")
    void somenteAlmoxarifeBaixa() {
        como("a", "almoxarife").contentType(ContentType.JSON)
                .body("{\"pecaUuid\":\"%s\",\"tipo\":\"CREDITO\",\"quantidade\":10,\"origem\":\"AJUSTE\",\"idempotencyKey\":\"c-1\"}"
                        .formatted(PECA))
                .when().post(BASE + "/internal/estoque/movimentos").then().statusCode(201);

        String corpo = "{\"quantidade\":4,\"motivo\":\"Peca danificada\"}";

        como("adm", "administrador").contentType(ContentType.JSON).body(corpo)
                .when().post(BASE + "/estoque/" + PECA + "/baixas")
                .then().statusCode(403).contentType(containsString("application/problem+json"))
                .body("detail", containsString("almoxarife"));

        como("a", "almoxarife").contentType(ContentType.JSON).body(corpo)
                .when().post(BASE + "/estoque/" + PECA + "/baixas")
                .then().statusCode(201).body("tipo", equalTo("DEBITO")).body("saldoAtualApos", equalTo(6));

        como("adm", "administrador").contentType(ContentType.JSON)
                .body("{\"pecaUuid\":\"%s\",\"tipo\":\"DEBITO\",\"quantidade\":1,\"origem\":\"AJUSTE\",\"idempotencyKey\":\"d-1\"}"
                        .formatted(PECA))
                .when().post(BASE + "/internal/estoque/movimentos").then().statusCode(403);
    }

    @Test
    @DisplayName("tokens de servico acessam a consulta interna de estoque")
    void servicoConsultaEstoque() {
        como("os", "service:os").when().get(BASE + "/internal/estoque/" + PECA).then().statusCode(200);
        como("os", "service:os").when().get(BASE + "/internal/estoque/abaixo-minimo").then().statusCode(200);
    }

    @Test
    @DisplayName("RN-038: definir minimo (almoxarife e administrador) reavalia e abre requisicao; negativo e 400")
    void definirMinimo() {
        como("a", "almoxarife").contentType(ContentType.JSON).body("{\"estoqueMinimo\":-1}")
                .when().put(BASE + "/estoque/" + PECA + "/minimo").then().statusCode(400)
                .contentType(containsString("application/problem+json"));

        como("adm", "administrador").contentType(ContentType.JSON).body("{\"estoqueMinimo\":5}")
                .when().put(BASE + "/estoque/" + PECA + "/minimo").then().statusCode(200)
                .body("estoqueMinimo", equalTo(5));

        como("a", "almoxarife").queryParam("motivo", "ESTOQUE_MINIMO")
                .when().get(BASE + "/requisicoes-compra").then().statusCode(200)
                .body("totalElements", equalTo(1))
                .body("content[0].itens[0].quantidade", equalTo(5))
                .body("content[0].pecaUuid", equalTo(PECA.toString()));

        como("mec", "mecanico").contentType(ContentType.JSON).body("{\"estoqueMinimo\":5}")
                .when().put(BASE + "/estoque/" + PECA + "/minimo").then().statusCode(403);
    }

    @Test
    @DisplayName("baixa manual sem saldo responde 409 (ERR-062); corpo invalido responde 400")
    void baixaInvalida() {
        como("a", "almoxarife").contentType(ContentType.JSON).body("{\"quantidade\":4,\"motivo\":\"x\"}")
                .when().post(BASE + "/estoque/" + PECA + "/baixas").then().statusCode(409);
        como("a", "almoxarife").contentType(ContentType.JSON).body("{\"quantidade\":0,\"motivo\":\"x\"}")
                .when().post(BASE + "/estoque/" + PECA + "/baixas").then().statusCode(400);
        como("a", "almoxarife").contentType(ContentType.JSON).body("{\"quantidade\":1,\"motivo\":\" \"}")
                .when().post(BASE + "/estoque/" + PECA + "/baixas").then().statusCode(400);
    }

    @Test
    @DisplayName("health check segue aberto sem token")
    void healthAberto() {
        given().when().get("/q/health/live").then().statusCode(200);
    }
}
