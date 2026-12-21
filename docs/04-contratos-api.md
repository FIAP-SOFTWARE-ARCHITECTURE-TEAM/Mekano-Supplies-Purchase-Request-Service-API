# Contratos de API — Mekano Supplies Purchase Request Service API

**Prefixo:** `/api/v4`
**Base local:** `http://localhost:8082/api/v4`
**Registry:** `http://localhost:8081/api/v4`

> **Status:** todos os endpoints descritos neste documento estão implementados:
> requisição de compra (com aprovação), NF de entrada, estoque (mínimo, baixa manual e API interna) e
> consumo/publicação de eventos da OS. Detalhes complementares em [`resources/`](resources/).
> Fonte normativa: `API_CONTRACTS.md` §5 do módulo Mekano.

---

## 1. Convenções

- JSON em UTF-8.
- Datas em ISO-8601.
- Valores monetários como número decimal.
- Paginação:
  - query `page` (default `0`) e `size` (default `20`, máximo `100`);
  - response com `content`, `page`, `size`, `totalElements`, `totalPages`.
- Erros no padrão **RFC 7807** (`application/problem+json`).

### 1.1 Autenticação e perfis (RN-046, RN-060)

Todo endpoint JAX-RS exige perfil explícito (`quarkus.security.jaxrs.deny-unannotated-endpoints=true`);
somente `/q/health/**` fica aberto às sondas. O Supplies **só valida** o JWT **EdDSA** emitido pela função de
login do Mekano-Serverless (`iss`/`aud` = `mekano-api`, claim `groups`); a chave pública vem de
`JWT_PUBLIC_KEY_LOCATION`. Envie `Authorization: Bearer <jwt>`.

| Perfil (`groups`) | Quem usa |
|---|---|
| `almoxarife` | Equipe do almoxarifado |
| `administrador` | Herda o almoxarife, **exceto** na baixa manual (RN-037) e na movimentação interna `POST /internal/estoque/movimentos`; é o único que **aprova** compra (RN-060) |
| `service:os`, `service:execution`, `service:billing`, `service:registry`, `service:supplies-purchase`, `service:estoque` | Tokens de serviço (`POST /auth/token/servico`) |

| Situação | Resposta |
|---|---|
| Token ausente, inválido ou expirado | `401` (ERR-070) |
| Perfil sem permissão no endpoint | `403` (ERR-071) |
| Aprovar sem ser administrador | `403` (ERR-072) |
| Baixa manual / movimentação interna sem ser almoxarife | `403` (ERR-073) |

Matriz de perfis por endpoint:

| Endpoint | Perfis |
|---|---|
| `POST /requisicoes-compra` | almoxarife, administrador e os serviços listados acima |
| `GET /requisicoes-compra`, `GET /requisicoes-compra/{uuid}`, `/enviar`, `/receber`, `/cancelar` | almoxarife, administrador |
| `POST /requisicoes-compra/{uuid}/aprovar` | **somente administrador** |
| `POST /nf-entrada`, `GET /nf-entrada`, `GET /nf-entrada/{uuid}`, `POST /nf-entrada/{uuid}/cancelar` | almoxarife, administrador |
| `PUT /estoque/{pecaUuid}/minimo` | almoxarife, administrador |
| `POST /estoque/{pecaUuid}/baixas` | **somente almoxarife** |
| `POST /internal/estoque/movimentos` | **somente almoxarife** (uso operacional, CR-007) |
| `GET /internal/estoque/{pecaUuid}`, `GET /internal/estoque/abaixo-minimo` | almoxarife, administrador e serviços |

### 1.2 Token de serviço usado pelo Supplies (chamadas ao Registry)

Ao chamar o Registry (`POST /internal/pecas/batch`) o Supplies envia `Authorization: Bearer <token de serviço>`:

1. `POST {AUTH_URL}/auth/token/servico` com `{"identificador": "supplies-purchase", "segredo": "<segredo>"}`;
2. resposta `200` `{"access_token", "token_type": "Bearer", "expires_in": 900}`;
3. o token fica em cache até o `exp` (900 s, com folga de 30 s) e é renovado sozinho.

Configuração (nunca versionar o segredo; vem do Secrets Manager `mekano/<env>/auth/servico/supplies-purchase`
injetado por variável): `AUTH_URL`, `SUPPLIES_SERVICE_ID` (default `supplies-purchase`) e
`SUPPLIES_SERVICE_SECRET`. Sem segredo configurado (dev/stub) o cabeçalho não é enviado.

---

## 2. Requisição de compra

### 2.1 Criar

```http
POST /api/v4/requisicoes-compra
Authorization: Bearer <jwt>
Content-Type: application/json

{
  "motivo": "ESTOQUE_MINIMO",
  "observacao": "Reposição de estoque",
  "itens": [
    { "pecaUuid": "55555555-5555-5555-5555-555555555555", "quantidade": 10 }
  ]
}
```

Resposta `201` (`RequisicaoCompraResponse`):

```json
{
  "uuid": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
  "status": "ABERTA",
  "motivo": "ESTOQUE_MINIMO",
  "observacao": "Reposição de estoque",
  "osUuid": null,
  "pecaUuid": "55555555-5555-5555-5555-555555555555",
  "aprovadoPor": null,
  "aprovadoEm": null,
  "itens": [
    {
      "pecaUuid": "55555555-5555-5555-5555-555555555555",
      "pecaCodigo": "PEA-001",
      "pecaDescricao": "Filtro de Óleo",
      "quantidade": 10,
      "valorUnitario": 45.90
    }
  ],
  "createdAt": "2026-11-26T10:00:00"
}
```

Regras:

- De 1 a **100 itens** (RN-045; mais que isso → `400`), sem peça duplicada, quantidade > 0.
- `motivo` público: somente `ESTOQUE_MINIMO`; outros valores → `400`.
  `ORDEM_SERVICO` nasce **só** da reserva sem saldo (evento da OS ou `POST /internal/estoque/movimentos`).
- Com uma única peça, `pecaUuid` é gravado. **Uma requisição `ESTOQUE_MINIMO` pendente (`ABERTA` ou `ENVIADA`) por peça**
  (RN-038-4, índice único parcial V12): a segunda → **`409` ERR-069**.
- Peça validada no Registry: inexistente/inativa → `404`/`409`; Registry fora → `503`.
- Snapshots de código, descrição e valor são gravados.

### 2.2 Listar

```http
GET /api/v4/requisicoes-compra?page=0&size=20&status=ABERTA&motivo=ESTOQUE_MINIMO&pecaUuid=...
```

### 2.3 Buscar por UUID

```http
GET /api/v4/requisicoes-compra/{uuid}
```

### 2.4 Enviar

`POST /api/v4/requisicoes-compra/{uuid}/enviar` — `ABERTA → ENVIADA`; transição inválida → `409`.

### 2.5 Aprovar (RN-060)

`POST /api/v4/requisicoes-compra/{uuid}/aprovar` — **somente administrador** (`403` ERR-072 para os demais).
`ABERTA`/`ENVIADA → COMPRA_APROVADA`; grava `aprovadoPor` e `aprovadoEm`; fora de `ABERTA`/`ENVIADA` → `409`.

### 2.6 Receber

`POST /api/v4/requisicoes-compra/{uuid}/receber` — **só após a aprovação**: `COMPRA_APROVADA → PRODUTO_RECEBIDO`; senão `409`.

### 2.7 Cancelar

`POST /api/v4/requisicoes-compra/{uuid}/cancelar` — somente `ABERTA → CANCELADA` (demais status → `409`);
requisição `ORDEM_SERVICO` não pode ser cancelada (`409`).

---

## 3. NF de entrada

### 3.1 Registrar

```http
POST /api/v4/nf-entrada
Authorization: Bearer <jwt>
Content-Type: application/json

{
  "requisicaoUuid": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
  "chaveAcesso": "12345678901234567890123456789012345678901234",
  "valorTotal": 459.00,
  "fornecedorNome": "Auto Peças Ltda"
}
```

- `fornecedorNome` é **obrigatório** (RN-041, máximo 150 caracteres); a nota **não guarda CNPJ** do fornecedor (ADR-016).

Resposta `201` (`NfEntradaResponse`):

```json
{
  "uuid": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
  "requisicaoUuid": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
  "chaveAcesso": "12345678901234567890123456789012345678901234",
  "valorTotal": 459.00,
  "fornecedorNome": "Auto Peças Ltda",
  "status": "ATIVA",
  "motivoCancelamento": null,
  "dataCancelamento": null,
  "createdAt": "2026-11-26T10:00:00",
  "itens": [
    {
      "pecaUuid": "55555555-5555-5555-5555-555555555555",
      "pecaCodigo": "PEA-001",
      "pecaDescricao": "Filtro de Oleo",
      "quantidade": 10,
      "valorUnitario": 45.90
    }
  ],
  "estoque": [
    {
      "movimentoUuid": "cccccccc-cccc-cccc-cccc-cccccccccccc",
      "pecaUuid": "55555555-5555-5555-5555-555555555555",
      "tipo": "CREDITO",
      "origem": "NF_ENTRADA",
      "quantidade": 10,
      "saldoAtualApos": 20,
      "saldoReservadoApos": 0,
      "idempotencyKey": "nf:bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb:55555555-5555-5555-5555-555555555555:CREDITO"
    }
  ]
}
```

Regras:

- Requisição precisa estar **recebida** (`PRODUTO_RECEBIDO`) → senão `409`.
- Chave com 44 dígitos e única → senão `400`/`409`.
- Valor > 0 e `fornecedorNome` informado → senão `400`; total diferente da soma dos itens → `400` (RN-041).
- **Uma NF `ATIVA` por requisição** (RN-040): outra NF ativa → **`409`** (índice único parcial V12, vale sob concorrência);
  só depois de cancelar a anterior.
- **Transação local**: salva a NF `ATIVA`, credita o estoque e grava os movimentos; falha → rollback total.

### 3.2 Listar

```http
GET /api/v4/nf-entrada?page=0&size=20&status=ATIVA&requisicaoUuid=...&chaveAcesso=...
```

Na listagem `itens` e `estoque` vêm vazios (use o `GET` por UUID). `status` inválido → `400`.

### 3.3 Buscar por UUID

`GET /api/v4/nf-entrada/{uuid}` — NF, itens da requisição e movimentos gerados.

### 3.4 Cancelar

```http
POST /api/v4/nf-entrada/{uuid}/cancelar
Content-Type: application/json

{ "motivo": "Nota emitida em duplicidade" }
```

`200` com a NF cancelada e os estornos; `400` motivo inválido (máx. 255); `404`; `409` NF já cancelada ou saldo
insuficiente (rollback; NF permanece `ATIVA`). Idempotência do estorno: `nf:<uuid>:<pecaUuid>:ESTORNO`.

---

## 4. Estoque

### 4.1 Definir estoque mínimo (RN-038)

```http
PUT /api/v4/estoque/{pecaUuid}/minimo
Content-Type: application/json

{ "estoqueMinimo": 5 }
```

`200` com o `EstoqueResponse`. Valor negativo → `400` (ERR-012); peça inexistente/inativa → `404` (ERR-033).
Reavalia na hora: se `disponivel < mínimo` (e mínimo > 0) e **não há** requisição `ESTOQUE_MINIMO` pendente para a
peça, abre uma; havendo, não abre outra e responde `200` normalmente.

### 4.2 Baixa manual (RN-037)

```http
POST /api/v4/estoque/{pecaUuid}/baixas
Content-Type: application/json

{ "quantidade": 2, "motivo": "Peça danificada" }
```

`201` com o movimento `DEBITO` de origem `AJUSTE`; `400` quantidade/motivo inválidos (ERR-013); `404`; **`409` sem saldo**
(ERR-062); **`403` para qualquer perfil que não seja almoxarife** (ERR-073, o administrador não herda).

### 4.3 Movimentar (API interna)

```http
POST /api/v4/internal/estoque/movimentos
Content-Type: application/json

{
  "pecaUuid": "55555555-5555-5555-5555-555555555555",
  "tipo": "RESERVA",
  "quantidade": 10,
  "origem": "EXTERNO",
  "referenciaUuid": "77777777-7777-7777-7777-777777777777",
  "idempotencyKey": "os:77777777-7777-7777-7777-777777777777:reserva:55555555-5555-5555-5555-555555555555"
}
```

Resposta `201` (aplicado) ou `200` (chave repetida, `idempotente: true`):

```json
{
  "uuid": "cccccccc-cccc-cccc-cccc-cccccccccccc",
  "pecaUuid": "55555555-5555-5555-5555-555555555555",
  "tipo": "RESERVA",
  "quantidade": 10,
  "saldoAtualApos": 3,
  "saldoReservadoApos": 10,
  "origem": "EXTERNO",
  "referenciaUuid": "77777777-7777-7777-7777-777777777777",
  "idempotencyKey": "os:77777777-7777-7777-7777-777777777777:reserva:55555555-5555-5555-5555-555555555555",
  "createdAt": "2026-11-27T10:00:00",
  "idempotente": false,
  "reservaPendente": true,
  "quantidadeFaltante": 7
}
```

Regras:

- Uso **operacional do almoxarife** (CR-007); a OS reserva por **evento**, não por este endpoint.
- Mesma `idempotencyKey` → `200`, sem alterar saldo; chave reutilizada com outra operação → `409`.
- `DEBITO`/`CONSUMO` sem saldo e `LIBERACAO`/`CONSUMO` sem reservado suficiente → `409`.
- **`RESERVA` sem saldo é aceita** (sem `409`): a resposta traz `reservaPendente: true` e `quantidadeFaltante` (parte sem
  cobertura) e o serviço **abre uma requisição `ORDEM_SERVICO`** (RN-011, RN-044) com o faltante e o `referenciaUuid`
  como OS. Nesse caso `referenciaUuid` é obrigatório (`400` se ausente). Reserva repetida (`200`) não abre outra.
- Peça inexistente ou inativa → `404` (RN-043).

### 4.4 Consultar saldo

`GET /api/v4/internal/estoque/{pecaUuid}` — `200` com `EstoqueResponse` (`saldoAtual`, `saldoReservado`, `disponivel`,
`estoqueMinimo`, `version`, carimbos). Peça inexistente/inativa → `404`.

### 4.5 Abaixo do mínimo

`GET /api/v4/internal/estoque/abaixo-minimo?page=0&size=20` — página de `EstoqueResponse`.

---

## 5. Integração com o Registry

### 5.1 Batch de peças

```http
POST http://localhost:8081/api/v4/internal/pecas/batch
Authorization: Bearer <token de serviço supplies-purchase>
Content-Type: application/json

{ "pecaUuids": ["55555555-...", "66666666-..."] }
```

Resposta: `{ "pecas": [{ "uuid", "codigo", "descricao", "valorUnitario", "isActive" }], "naoEncontradas": [] }`.
O Supplies consulta em lotes de até 100 UUIDs.

### 5.2 Falhas do Registry

| Situação | Comportamento |
|---|---|
| Registry ou login de serviço indisponível, timeout ou resposta inválida | `503` |
| Peça não encontrada | `404` |
| Peça inativa | `409` (criação de requisição) / `404` (estoque) |

> A NF **não** depende do Registry para creditar/estornar estoque.

---

## 6. Eventos da OS (Saga coreografada, RN-049)

| Evento consumido (fila `supplies-os-events.fifo`) | Efeito |
|---|---|
| `ReservaPecasSolicitada` | Reserva as peças; faltante abre requisição `ORDEM_SERVICO`; peça inexistente/inativa → publica `ReservaPecasRecusada` |
| `OSFinalizada` | Consome o reservado (`CONSUMO`) |
| `OSCancelada` | Libera o reservado e devolve o consumido |
| `OsTransitioned` (`FINALIZADA → EM_EXECUCAO`) | Desfaz a baixa (compensação, RN-014) |

Idempotência por `eventId` em `processed_events`, na mesma transação do estoque. Publicação em `os-inbound.fifo` por
outbox + relay. Consumidor e relay vêm **desligados** (`SUPPLIES_SQS_CONSUMER_ENABLED`, `SUPPLIES_OUTBOX_RELAY_ENABLED`);
filas e IAM vêm do Terraform (`terraform/app/messaging.tf`).

---

## 7. Máquina de estados da requisição

```text
ABERTA ──enviar──► ENVIADA
  │                  │
  ├──────aprovar─────┴──► COMPRA_APROVADA ──receber──► PRODUTO_RECEBIDO
  │
  └──cancelar──► CANCELADA   (só a partir de ABERTA; nunca ORDEM_SERVICO)
```

- Pendente = `ABERTA` ou `ENVIADA`; só o administrador aprova.
- `receber` exige `COMPRA_APROVADA`. Demais transições → `409`.

---

## 8. Códigos de erro

| Status | Quando |
|---|---|
| `400` | Validação de entrada, chave inválida, valor <= 0, mais de 100 itens |
| `401` | Token ausente/inválido (ERR-070) |
| `403` | Perfil sem permissão (ERR-071, ERR-072, ERR-073) |
| `404` | Requisição/NF/peça não encontrada ou peça inativa no estoque |
| `409` | Duplicidade, transição inválida, saldo insuficiente, requisição mínima pendente (ERR-069), NF ativa duplicada |
| `503` | Registry indisponível |
| `500` | Erro inesperado |

---

## 9. OpenAPI

- Swagger UI: `http://localhost:8082/q/swagger-ui`
- OpenAPI JSON: `http://localhost:8082/q/openapi`
