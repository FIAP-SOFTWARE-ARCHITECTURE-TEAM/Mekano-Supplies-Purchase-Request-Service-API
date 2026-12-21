# RequisicaoCompraResource — ciclo de vida da requisição de compra

**Código:** `supplies-rest/src/main/java/com/fiap/mekano/supplies/rest/api/RequisicaoCompraResource.java`
**Base:** `http://localhost:8082/api/v4` · **Path do resource:** `/requisicoes-compra`
**Porta de entrada:** `RequisicaoCompraServicePort` → `RequisicaoCompraService`
**Tabelas:** `requisicoes_compra`, `itens_requisicao_compra`; cria linha em `estoque` sob demanda

---

## 1. Finalidade

Gerencia o pedido de compra de peças/insumos: criação, envio ao fornecedor, recebimento, cancelamento e consulta. É o elo entre a detecção de **estoque mínimo** e a entrada da mercadoria (que depois vira NF em `NfEntradaResource.md`).

A criação pública sempre nasce `ABERTA` com motivo `ESTOQUE_MINIMO`. O motivo `ORDEM_SERVICO` nasce da **reserva sem saldo** (evento `ReservaPecasSolicitada` ou `POST /internal/estoque/movimentos`, RN-011) e guarda `osUuid`; por isso o cancelamento dessas requisições é proibido. A compra só é recebida depois de **aprovada pelo administrador** (RN-060).

> **Autenticação (RN-046, RN-060):** JWT EdDSA do Mekano-Serverless (`Authorization: Bearer`). Criar aceita almoxarife, administrador e tokens de serviço; enviar, receber, cancelar e consultar aceitam almoxarife e administrador; **aprovar é somente do administrador** (`403` ERR-072 para os demais). Sem token → `401` (ERR-070).

---

## 2. Endpoints

| Método | Path completo | Sucesso | Erros | Efeito |
|---|---|---|---|---|
| `POST` | `/api/v4/requisicoes-compra` | `201` + `Location` | `400`, `404`, `409`, `503` | Cria `ABERTA`, valida peças no Registry, guarda snapshots e cria linha de estoque |
| `POST` | `/api/v4/requisicoes-compra/{uuid}/enviar` | `200` | `404`, `409` | `ABERTA → ENVIADA` |
| `POST` | `/api/v4/requisicoes-compra/{uuid}/aprovar` | `200` | `403`, `404`, `409` | **Somente administrador**: `ABERTA`/`ENVIADA → COMPRA_APROVADA`; grava `aprovadoPor` e `aprovadoEm` |
| `POST` | `/api/v4/requisicoes-compra/{uuid}/receber` | `200` | `404`, `409` | `COMPRA_APROVADA → PRODUTO_RECEBIDO` (só após a aprovação) |
| `POST` | `/api/v4/requisicoes-compra/{uuid}/cancelar` | `200` | `404`, `409` | `ABERTA → CANCELADA`; bloqueia motivo `ORDEM_SERVICO` |
| `GET` | `/api/v4/requisicoes-compra?page=0&size=20&status=ABERTA&motivo=ESTOQUE_MINIMO&pecaUuid=…` | `200` | `400` | Lista paginada |
| `GET` | `/api/v4/requisicoes-compra/{uuid}` | `200` | `404` | Busca por UUID |

Paginação: `page` default `0`, `size` default `20`, máximo `100`.

Filtros: `status` e `motivo` aceitam os nomes dos enums (case-insensitive); valor inválido → `400`. `pecaUuid` é `UUID`.

---

## 3. DTOs de entrada

### `CreateRequisicaoCompraRequest`

| Campo | Tipo | Validação | Observação |
|---|---|---|---|
| `itens` | `List<ItemRequisicaoCompraRequest>` | `@NotEmpty`, `@Valid` | Pelo menos 1 |
| `observacao` | `String` | `@Size(max=255)` | Opcional |
| `motivo` | `String` | sem anotação | Aceito por compatibilidade; **apenas `ESTOQUE_MINIMO`** é permitido |

`validarMotivoPublico()` rejeita qualquer outro valor com `400`. Mesmo assim, `RequisicaoCompraDtoMapper.toCommand()` **não propaga** `motivo`: ele monta `CreateRequisicaoCompraCommand(itens, observacao)` e o domínio grava `MotivoRequisicao.ESTOQUE_MINIMO`.

### `ItemRequisicaoCompraRequest`

| Campo | Tipo | Validação |
|---|---|---|
| `pecaUuid` | `UUID` | `@NotNull` |
| `quantidade` | `Long` | `@NotNull`, `@Positive` |

```json
{
  "motivo": "ESTOQUE_MINIMO",
  "observacao": "Reposição de estoque",
  "osUuid": null,
  "pecaUuid": "55555555-5555-5555-5555-555555555555",
  "aprovadoPor": null,
  "aprovadoEm": null,
  "itens": [
    { "pecaUuid": "55555555-5555-5555-5555-555555555555", "quantidade": 10 }
  ]
}
```

> Para criar uma requisição com `motivo=ORDEM_SERVICO` (fluxo de Orçamento) **ainda não existe endpoint**: é uma operação interna futura. Não tente enviar esse valor no `POST` público — retorna `400`.

---

## 4. DTOs de saída

### `RequisicaoCompraResponse`

| Campo | Tipo | Significado |
|---|---|---|
| `uuid` | `UUID` | UUID da requisição |
| `status` | `String` | `ABERTA`, `ENVIADA`, `COMPRA_APROVADA`, `PRODUTO_RECEBIDO`, `CANCELADA` |
| `motivo` | `String` | `ESTOQUE_MINIMO` ou `ORDEM_SERVICO` |
| `observacao` | `String` | Opcional |
| `osUuid` | `UUID` | OS de origem (somente `ORDEM_SERVICO`; `null` nas demais) |
| `pecaUuid` | `UUID` | Peça da requisição `ESTOQUE_MINIMO` de peça única (RN-038-4); `null` caso contrário |
| `aprovadoPor` / `aprovadoEm` | `String` / `LocalDateTime` | Quem e quando aprovou (RN-060); `null` até a aprovação |
| `itens` | `ItemRequisicaoCompraResponse[]` | Snapshots do catálogo |
| `createdAt` | `LocalDateTime` | ISO-8601 |

`ItemRequisicaoCompraResponse`: `pecaUuid`, `pecaCodigo`, `pecaDescricao`, `quantidade`, `valorUnitario`. Código, descrição e valor são **snapshots do Registry** no momento da criação — não mudam se o catálogo for alterado depois.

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
  "createdAt": "2026-11-29T10:00:00"
}
```

### `RequisicaoCompraPageResponse`

`content: RequisicaoCompraResponse[]`, `page`, `size`, `totalElements`, `totalPages`.

---

## 5. Models e enums — por que cada valor existe

### `StatusRequisicao`

| Valor | Por que existe |
|---|---|
| `ABERTA` | Estado inicial de toda criação pública; aguardando envio ao fornecedor |
| `ENVIADA` | Existe pois o pedido precisa ser enviado e acompanhado (`POST /enviar`) |
| `COMPRA_APROVADA` | Compra aprovada pelo **administrador** (RN-060, `POST /aprovar`), a partir de `ABERTA`/`ENVIADA`; registra `aprovadoPor`/`aprovadoEm`. É o único estado de onde se pode `receber`. |
| `PRODUTO_RECEBIDO` | Existe pois é o **pré-requisito da NF** (`POST /nf-entrada` exige este status) |
| `CANCELADA` | Estado terminal da requisição aberta que não será comprada |

Transições:

```text
ABERTA ──enviar──► ENVIADA
  │                  │
  ├──────aprovar─────┴──► COMPRA_APROVADA ──receber──► PRODUTO_RECEBIDO
  │
  └──cancelar──► CANCELADA   (só de ABERTA; nunca ORDEM_SERVICO)
```

### `MotivoRequisicao`

| Valor | Por que existe / quem vai usar |
|---|---|
| `ESTOQUE_MINIMO` | Existe para a reposição: no monólito, `EstoqueMinimoObserver` cria a requisição quando o saldo atinge o mínimo. É o único motivo aceito na criação pública. |
| `ORDEM_SERVICO` | Nasce da **reserva sem saldo** de uma OS (RN-011): evento `ReservaPecasSolicitada` ou `RESERVA` em `POST /internal/estoque/movimentos`; guarda `osUuid` e o faltante. Criar uma requisição pública com esse motivo é inválido (`400`) e `cancelar()` bloqueia `409` para não desvincular a OS. |

### Outros models

| Model | Papel |
|---|---|
| `RequisicaoCompra` | Agregado com `id`, `itens`, `status`, `motivo`, `observacao`, `createdAt`; transições retornam **nova instância** (`comStatus`) |
| `ItemRequisicaoCompra` | Guarda `pecaUuid` + snapshots `pecaCodigo`, `pecaDescricao`, `valorUnitario` + `quantidade` |
| `Estoque` | Criado com saldo 0 via `obterOuCriar` para cada peça da requisição; nenhum movimento é gerado aqui (isso só acontece na NF) |

### Origem relacionada

`OrigemMovimentoEstoque.REQUISICAO_COMPRA` existe no enum para identificar movimentos ligados a uma requisição. **Hoje não é emitido**: a criação apenas garante a linha de estoque; o crédito ocorre na NF com `NF_ENTRADA`.

---

## 6. Fluxo interno

```mermaid
sequenceDiagram
    participant A as Almoxarife / Orçamento (futuro)
    participant R as RequisicaoCompraResource
    participant S as RequisicaoCompraService
    participant P as PecaCatalogPort (Registry)
    participant E as EstoqueServicePort
    participant DB as mekano_supplies

    A->>R: POST /requisicoes-compra
    R->>R: validarMotivoPublico (só ESTOQUE_MINIMO)
    R->>S: toCommand + criar
    S->>S: valida itens (≥1, qtd>0, sem duplicata)
    S->>P: POST /api/v4/internal/pecas/batch
    P-->>S: pecas + naoEncontradas
    S->>E: obterOuCriar(pecaUuid) para cada peça
    E->>DB: INSERT ... ON CONFLICT DO NOTHING + lock
    S->>DB: save(requisicao ABERTA)
    R-->>A: 201 + Location
```

`criar`, `enviar`, `receber` e `cancelar` são `@Transactional`. `buscar` e `listar` são leituras.

---

## 7. Regras de negócio e erros

| Situação | Resposta |
|---|---|
| `itens` vazio / `pecaUuid` nulo / quantidade ≤ 0 | `400` |
| Mesma peça em mais de um item | `400` |
| `motivo` diferente de `ESTOQUE_MINIMO` na criação | `400` |
| Peça não encontrada no Registry | `404` |
| Peça inativa no Registry (`isActive=false`) | `409` |
| Registry indisponível / resposta nula / timeout | `503` |
| UUID inexistente | `404` |
| Transição de status inválida | `409` |
| Cancelar requisição `ORDEM_SERVICO` | `409` |
| Segunda requisição `ESTOQUE_MINIMO` pendente (`ABERTA`/`ENVIADA`) para a mesma peça (índice único parcial `ux_requisicoes_minimo_pendente`, V12) | `409` (ERR-069) |
| Aprovar sem ser administrador | `403` (ERR-072) |
| Aprovar requisição que não está pendente | `409` |
| Receber sem aprovação prévia | `409` |
| Mais de 100 itens (RN-045) | `400` |
| Filtro `status`/`motivo` inválido | `400` |

Erros seguem RFC 7807 (`application/problem+json`). Paginação normaliza `page<0 → 0`, `size<=0 → 20`, `size>100 → 100`.

---

## 8. Quem consome qual endpoint

> Seção de integração para os futuros microsserviços de **Ordem de Serviço** e **Orçamento**.

| Consumidor | Cenário | Endpoint | Observação |
|---|---|---|---|
| Almoxarife / Alerta | Repor estoque mínimo | `POST /requisicoes-compra` | motive `ESTOQUE_MINIMO` (ou omitir) |
| Compras | Enviar pedido | `POST /requisicoes-compra/{uuid}/enviar` | `ABERTA → ENVIADA` |
| Recebimento | Confirmar chegada | `POST /requisicoes-compra/{uuid}/receber` | Só após aprovada; habilita a NF |
| Financeiro | Cancelar pedido aberto | `POST /requisicoes-compra/{uuid}/cancelar` | Falha com `409` se `motivo=ORDEM_SERVICO` |
| **Orçamento** | Checar se a peça já está sendo comprada | `GET /requisicoes-compra?pecaUuid=…&status=…` | Somente leitura; disponível hoje |
| **Ordem de Serviço** | Reservar peças da OS | evento `ReservaPecasSolicitada` (sem chamada REST) | O faltante abre requisição `ORDEM_SERVICO` com `osUuid` |
| Administrador | Aprovar a compra | `POST /requisicoes-compra/{uuid}/aprovar` | `ABERTA`/`ENVIADA → COMPRA_APROVADA` |
| **Ordem de Serviço** | Saber se a reposição chegou antes de reservar/consumir | `GET /requisicoes-compra/{uuid}` → conferir `PRODUTO_RECEBIDO` | Depois, use `EstoqueResource.md` |

Fluxo ponta a ponta esperado:

```text
Orçamento aprovado sem estoque
  → requisição ORDEM_SERVICO (faltante da reserva) → aprovar (administrador) → receber → NF
  → POST /requisicoes-compra/{uuid}/receber  → PRODUTO_RECEBIDO
  → POST /nf-entrada                        → CREDITO em estoque
  → POST /internal/estoque/movimentos        → RESERVA (OS) → CONSUMO (execução)
```

Hoje, sem a operação interna de `ORDEM_SERVICO`, o caminho público é somente o de `ESTOQUE_MINIMO`.

---

## 9. Relação com o monólito `Mekano-API`

| Monólito | Supplies |
|---|---|
| `RequisicaoCompra.criarParaMinimo()` → `ABERTA`, `ESTOQUE_MINIMO` | `RequisicaoCompra.criar()` → `ABERTA`, `ESTOQUE_MINIMO` |
| `RequisicaoCompra.criarParaOrcamento()` → `COMPRADA` (aprovação automática) | `COMPRA_APROVADA` preparada para o fluxo futuro de Orçamento |
| `EstoqueMinimoObserver` cria requisição ao atingir mínimo | RF mantido; descoberta via `GET /internal/estoque/abaixo-minimo` |
| `PecaOrcamentoObserver` + `MotivoRequisicao.ORDEM_SERVICO` | `ORDEM_SERVICO` mantido; `cancelar()` bloqueia |
| `StatusRequisicao.RECEBIDA` | `PRODUTO_RECEBIDO` |
| `Peca` continha estoque; requisição referenciava `peca_id` | `peca_uuid` lógico + linha de estoque criada sob demanda |

---

## 10. Fontes

- `RequisicaoCompraResource.java`, `dto/CreateRequisicaoCompraRequest.java`, `dto/ItemRequisicaoCompraRequest.java`, `dto/RequisicaoCompraResponse.java`, `dto/ItemRequisicaoCompraResponse.java`, `mapper/RequisicaoCompraDtoMapper.java`
- `RequisicaoCompraService.java`, `RequisicaoCompra.java`, `ItemRequisicaoCompra.java`, `StatusRequisicao.java`, `MotivoRequisicao.java`
- `RequisicaoCompraRepositoryImpl.java`, `PecaCatalogPort.java`, `db/migration/V1__create_requisicoes_compra.sql`, `V2__create_itens_requisicao_compra.sql`
- `docs/04-contratos-api.md`, `docs/adr/ADR-003-ownership-estoque.md`
- `Mekano-API/docs/MEKANO_DOCUMENTATION.md` (RF13/RF14), `docs/EventStorming_Mermaid.md`, `docs/sequence-diagrams/requisicao-compra-estoque-minimo.md`, `mekano-domain/.../RequisicaoCompra.java`, `mekano-infrastructure/.../observer/EstoqueMinimoObserver.java`, `PecaOrcamentoObserver.java`
