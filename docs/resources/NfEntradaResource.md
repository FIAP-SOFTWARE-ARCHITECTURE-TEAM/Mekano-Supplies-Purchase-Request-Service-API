# NfEntradaResource — NF de entrada com crédito e estorno de estoque

**Código:** `supplies-rest/src/main/java/com/fiap/mekano/supplies/rest/api/NfEntradaResource.java`
**Base:** `http://localhost:8082/api/v4` · **Path do resource:** `/nf-entrada`
**Porta de entrada:** `NfEntradaServicePort` → `NfEntradaService`
**Tabelas:** `nf_entradas`, `movimentos_estoque`, `estoque` (todas no banco `mekano_supplies`)

---

## 1. Finalidade

Registra a nota fiscal de entrada de mercadorias e **credita o estoque na mesma transação local**, e cancela a NF **estornando** o estoque também na mesma transação. A NF só pode ser registrada depois que a requisição de compra atingiu `PRODUTO_RECEBIDO`.

Consumidores diretos: Financeiro/Compras (`POST`, `GET`, cancelamento). Consumidores indiretos: **Ordem de Serviço e Orçamento**, que passam a encontrar saldo disponível para `RESERVA`/`CONSUMO` após o crédito. Eles não chamam este resource — consomem `EstoqueResource.md`.

> **Autenticação (RN-046):** JWT EdDSA do Mekano-Serverless (`Authorization: Bearer`); perfis `almoxarife` e `administrador` em todos os endpoints. Sem token → `401` (ERR-070); outro perfil → `403` (ERR-071).

---

## 2. Endpoints

| Método | Path completo | Sucesso | Erros | Efeito |
|---|---|---|---|---|
| `POST` | `/api/v4/nf-entrada` | `201` + `Location` | `400`, `404`, `409` | Salva NF `ATIVA`, credita estoque por item e grava movimentos `CREDITO` |
| `GET` | `/api/v4/nf-entrada?page=0&size=20&status=ATIVA&requisicaoUuid=…&chaveAcesso=…` | `200` | `400` | Lista paginada (sem itens e sem movimentos — ver §4) |
| `GET` | `/api/v4/nf-entrada/{uuid}` | `200` | `404` | NF + itens da requisição + movimentos gerados |
| `POST` | `/api/v4/nf-entrada/{uuid}/cancelar` | `200` | `400`, `404`, `409` | Marca `CANCELADA`, debita estoque por item e grava movimentos `DEBITO` (estorno) |

Paginação: `page` default `0`, `size` default `20`, máximo `100`.

Filtros de listagem:

- `status`: `ATIVA` ou `CANCELADA` (case-insensitive); qualquer outro valor → `400`.
- `chaveAcesso`: se informado, deve ter exatamente 44 dígitos; senão `400`.
- `requisicaoUuid`: `UUID`.

---

## 3. DTOs de entrada

### `CreateNfEntradaRequest`

| Campo | Tipo | Validação | Observação |
|---|---|---|---|
| `requisicaoUuid` | `UUID` | `@NotNull` | Deve existir e estar `PRODUTO_RECEBIDO` |
| `chaveAcesso` | `String` | `@NotBlank`, `@Pattern(\d{44})` | 44 dígitos, única no banco |
| `valorTotal` | `BigDecimal` | `@NotNull`, `@DecimalMin("0.01")` | Arredondado para 2 casas no domínio |
| `fornecedorNome` | `String` | `@NotBlank`, `@Size(max=150)` | Nome do fornecedor (RN-041); a nota **não guarda CNPJ** do fornecedor (ADR-016) |

`NfEntradaDtoMapper.toCommand()` → `CreateNfEntradaCommand(requisicaoUuid, chaveAcesso, valorTotal, fornecedorNome)`. **Os itens não são enviados**: são derivados da requisição.

```json
{
  "requisicaoUuid": "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
  "chaveAcesso": "12345678901234567890123456789012345678901234",
  "valorTotal": 459.00,
  "fornecedorNome": "Auto Peças Ltda",
  "fornecedorNome": "Auto Peças Ltda"
}
```

### `CancelarNfEntradaRequest`

| Campo | Tipo | Validação |
|---|---|---|
| `motivo` | `String` | `@NotBlank`, `@Size(max=255)` |

```json
{ "motivo": "Nota emitida em duplicidade" }
```

> O resource aceita `request == null` (`motivo = null`), mas `NfEntrada.cancelar()` exige motivo não em branco → na prática **o corpo é obrigatório** e sua ausência resulta em `400`.

---

## 4. DTOs de saída

### `NfEntradaResponse`

| Campo | Tipo | Significado |
|---|---|---|
| `uuid` | `UUID` | UUID da NF |
| `requisicaoUuid` | `UUID` | Requisição de origem |
| `chaveAcesso` | `String` | 44 dígitos |
| `valorTotal` | `BigDecimal` | 2 casas decimais |
| `fornecedorNome` | `String` | Fornecedor informado no registro (RN-041) |
| `status` | `String` | `ATIVA` ou `CANCELADA` |
| `motivoCancelamento` | `String` | `null` enquanto ativa |
| `dataCancelamento` | `LocalDateTime` | `null` enquanto ativa |
| `createdAt` | `LocalDateTime` | ISO-8601 |
| `itens` | `ItemRequisicaoCompraResponse[]` | Snapshot dos itens da requisição |
| `estoque` | `NfEntradaEstoqueResponse[]` | Movimentos gerados pela NF |

`ItemRequisicaoCompraResponse`: `pecaUuid`, `pecaCodigo`, `pecaDescricao`, `quantidade`, `valorUnitario`.
`NfEntradaEstoqueResponse`: `movimentoUuid`, `pecaUuid`, `tipo`, `origem`, `quantidade`, `saldoAtualApos`, `saldoReservadoApos`, `idempotencyKey`.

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
  "createdAt": "2026-11-29T10:00:00",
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

> `docs/04-contratos-api.md` foi atualizado para usar estes oito campos. O DTO continua sendo a fonte da verdade.

### `NfEntradaPageResponse`

`content: NfEntradaResponse[]`, `page`, `size`, `totalElements`, `totalPages`.

> **Atenção ao integrar:** `NfEntradaDtoMapper.toPageResponse()` usa `toResponse(NfEntrada)`, que preenche `itens=[]` e `estoque=[]`. Para obter itens e movimentos, chame `GET /nf-entrada/{uuid}`.

---

## 5. Models e enums envolvidos

| Tipo | Por que existe | Onde é usado |
|---|---|---|
| `NfEntrada` | Representa a nota com chave, valor, vínculo com a requisição e ciclo `ATIVA → CANCELADA` | Criada em `registrar`, reconstituída no cancelamento |
| `StatusNfEntrada.ATIVA` | NF válida; habilita cancelamento | Estado inicial |
| `StatusNfEntrada.CANCELADA` | NF estornada; impede novo cancelamento (`409`) | Após `cancelar` |
| `RequisicaoCompra` | Fonte dos itens e do gate de status | `PRODUTO_RECEBIDO` é obrigatório para registrar NF |
| `TipoMovimentoEstoque.CREDITO` | Existe pois a entrada de mercadoria **aumenta o saldo físico** | `saldoAtual += quantidade` por item |
| `TipoMovimentoEstoque.DEBITO` | Existe pois o cancelamento precisa **estornar** o crédito | `saldoAtual -= quantidade` por item |
| `OrigemMovimentoEstoque.NF_ENTRADA` | Rastreia o crédito no ledger | Movimento com chave `nf:<nfUuid>:<pecaUuid>:CREDITO` |
| `OrigemMovimentoEstoque.NF_ENTRADA_CANCELAMENTO` | Distingue estorno de uma baixa comum | Movimento com chave `nf:<nfUuid>:<pecaUuid>:ESTORNO` |

`referenciaUuid` de todos os movimentos é o `nfUuid`, o que permite `findByReferenciaUuid(nf.getId())` montar o campo `estoque` da resposta.

---

## 6. Fluxo interno

```mermaid
sequenceDiagram
    participant F as Financeiro / Compras
    participant R as NfEntradaResource
    participant S as NfEntradaService
    participant QR as RequisicaoCompraRepository
    participant NR as NfEntradaRepository
    participant ES as EstoqueService
    participant DB as mekano_supplies

    F->>R: POST /nf-entrada
    R->>S: toCommand + registrar
    S->>QR: findById(requisicaoUuid)
    S->>S: exige status PRODUTO_RECEBIDO (senão 409)
    S->>NR: findByChaveAcesso (duplicada → 409)
    S->>NR: save(NF ATIVA)
    loop cada item da requisição
        S->>ES: movimentar(CREDITO, NF_ENTRADA, nf:<nf>:<peca>:CREDITO)
        ES->>DB: lock + UPDATE estoque + INSERT movimento
    end
    S-->>R: NfEntradaDetalhe(nf, itens, movimentos)
    R-->>F: 201 + Location
```

Cancelamento segue o mesmo caminho com `DEBITO`, `origem=NF_ENTRADA_CANCELAMENTO`, sufixo `ESTORNO`, e `nf.cancelar(motivo)`. Tudo é `@Transactional`: se qualquer estorno falhar por saldo insuficiente, a NF **continua `ATIVA`** e nenhum movimento é gravado.

---

## 7. Regras de negócio e erros

| Regra | Falha |
|---|---|
| Requisição precisa existir | `404` |
| Requisição precisa estar `PRODUTO_RECEBIDO` | `409` |
| Chave de acesso com 44 dígitos | `400` |
| Chave de acesso já cadastrada | `409` |
| `valorTotal > 0` | `400` |
| `fornecedorNome` obrigatório, até 150 caracteres | `400` |
| Uma NF `ATIVA` por requisição (RN-040): índice único parcial `ux_nf_entradas_requisicao_ativa` (V12, PostgreSQL), vale sob concorrência | `409` |
| NF a cancelar precisa existir / estar `ATIVA` | `404` / `409` |
| Motivo do cancelamento em branco ou > 255 | `400` |
| Saldo insuficiente no estorno | `409` + rollback |
| Filtro `status`/`chaveAcesso` inválido | `400` |

Não existe flag `estoque_creditado` nem endpoint de reprocessamento: crédito/estorno e NF são atômicos no mesmo banco (ADR-005). A NF **não** depende do Registry.

Erros seguem RFC 7807 (`application/problem+json`).

---

## 8. Quem consome qual endpoint

| Consumidor | Cenário | Endpoint |
|---|---|---|
| Financeiro | Registrar NF após recebimento | `POST /api/v4/nf-entrada` |
| Financeiro | Conferir notas por status/requisição/chave | `GET /api/v4/nf-entrada?…` |
| Financeiro | Cancelar nota emitida em duplicidade | `POST /api/v4/nf-entrada/{uuid}/cancelar` |
| Compras / Recebimento | Saber se a mercadoria já foi creditada | `GET /api/v4/nf-entrada/{uuid}` → `estoque[]` |
| **Ordem de Serviço / Orçamento** | Saber quando a reposição chegou para liberar reserva/consumo | Indireto: `POST /requisicoes-compra/{uuid}/receber` → `POST /nf-entrada` → `GET /internal/estoque/{pecaUuid}` (ver `RequisicaoCompraResource.md` e `EstoqueResource.md`) |

Ordem recomendada de integração para OS/Orçamento:

```text
requisição PRODUTO_RECEBIDO → NF registrada (CREDITO) → estoque disponível → RESERVA/CONSUMO
```

---

## 9. Relação com o monólito `Mekano-API`

| Monólito | Supplies |
|---|---|
| RF15: FINANCEIRO cadastra NF e `NfEntradaService` chama `pecaRepository.creditarSaldo(...)` | `POST /nf-entrada` + `CREDITO` no ledger local |
| NF e `Peca` no mesmo banco | NF, estoque e ledger no banco `mekano_supplies` — transação local ACID |
| EventStorming: “Nota cadastrada pelo FINANCEIRO” → “Atualiza Saldo do Estoque” | `NfEntradaService.movimentar(...)` chama `EstoqueServicePort` |
| Sem ledger de movimentos | `movimentos_estoque` com `idempotency_key` única |
| Cancelamento não era tratado como estorno | `POST /{uuid}/cancelar` com `DEBITO` + `NF_ENTRADA_CANCELAMENTO` |

---

## 10. Notas de contrato e fontes

- `README.md` e `docs/04-contratos-api.md` foram atualizados: NF de entrada está implementada e não é mais descrita como pendente da Sprint 3.
- O exemplo de `estoque` em `04-contratos-api.md` agora usa os campos reais de `NfEntradaEstoqueResponse` (§4).
- `motivo` do cancelamento é obrigatório na prática, embora o resource trate corpo nulo de forma tolerante (§3).
- `GET /nf-entrada` devolve `itens=[]` e `estoque=[]`; use `GET /nf-entrada/{uuid}` para ver itens e movimentos (§4).

Fontes: `NfEntradaResource.java`, `dto/CreateNfEntradaRequest.java`, `dto/CancelarNfEntradaRequest.java`, `dto/NfEntradaResponse.java`, `dto/NfEntradaEstoqueResponse.java`, `mapper/NfEntradaDtoMapper.java`, `NfEntradaService.java`, `NfEntrada.java`, `StatusNfEntrada.java`, `NfEntradaRepositoryImpl.java`, `V5__create_nf_entradas.sql`, `docs/adr/ADR-005-idempotencia-estoque.md`, `Mekano-API/docs/MEKANO_DOCUMENTATION.md` (RF15) e `docs/EventStorming_Mermaid.md`.
