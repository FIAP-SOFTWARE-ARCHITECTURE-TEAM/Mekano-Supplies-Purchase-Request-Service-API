# Testes e Postman — Mekano Supplies Purchase Request Service API

**Branch final:** `test/sprint-5-testes-e-postman`
**Base URL:** `http://localhost:8082/api/v4`
**Registry:** `http://localhost:8081/api/v4`

---

## 1. Estratégia

A implementação (Sprints 1–4) mantém o build verde com testes mínimos das novas classes. A **migração completa** dos testes existentes do monólito e a **organização dos JSONs do Postman** foram concentradas na branch final `test/sprint-5-testes-e-postman`, após o Sprint 4. O status detalhado está na §6; a validação final da suíte e do Newman foi executada em 2026-11-29 com Registry e Supplies no ar.

Tipos de teste:

| Tipo | Ferramenta | O que cobre |
|---|---|---|
| Unitário de domínio | JUnit 5 + AssertJ | Requisição, NF, estoque, movimentos |
| Unitário de application | JUnit 5 + Mockito | Services, validações, ports |
| Integração | QuarkusTest + H2 em memória (`MODE=PostgreSQL`) | Repositórios, seed e mappers |
| Migrations | PostgreSQL 16 via Docker Compose + Flyway | V1–V6 e seed aplicados no banco real |
| REST | QuarkusTest + RestAssured | Resources, DTOs, status, Problem Details |
| Contrato | WireMock | Cliente do batch do Registry |
| Concorrência | JUnit 5 + transações paralelas | Débitos/reservas sem lost update |
| Idempotência | JUnit 5 + banco real | Mesma `idempotency_key` não duplica |
| E2E | Postman/Newman | Registry + Supplies |

---

## 2. Migração dos testes do monólito

Origem: `../Mekano-API/*/src/test`.

### 2.1 Domínio (`mekano-domain/src/test`)

| Teste de origem | Destino no Supplies | Observação |
|---|---|---|
| `RequisicaoCompraTest` | `supplies-domain` | Migrar integralmente |
| `NfEntradaTest` | `supplies-domain` | Adaptar para incluir status/cancelamento |
| `PecaTest` | `supplies-domain` | Migrar **somente as partes de estoque** para `EstoqueTest`/`MovimentoEstoqueTest` |
| `DomainRecordsTest` | `supplies-domain` | Adaptar aos records do Supplies |

**Não migrar:** `ClienteTest`, `VeiculoTest`, `ServicoTest`, `UserTest`, `OrcamentoTest`, `ItemOrcamentoTest`, `OrdemDeServico*`, eventos de OS/pagamento.

### 2.2 Application (`mekano-application/src/test`)

| Teste de origem | Destino no Supplies | Observação |
|---|---|---|
| `RequisicaoCompraServiceTest` | `supplies-application` | Migrar integralmente |
| `NfEntradaServiceTest` | `supplies-application` | Adaptar para estoque local e cancelamento |
| `PecaServiceTest` | `supplies-application` | Migrar **somente as partes de estoque** para `EstoqueServiceTest` |

**Não migrar:** `ClienteServiceTest`, `VeiculoServiceTest`, `ServicoServiceTest`, `OrcamentoServiceTest`, `OrdemDeServicoServiceTest`, `MockPaymentServiceTest`, `WhatsApp*`, `Auth*`, `AdminUserServiceTest`, `OsAudit*`, `CobrancaEmitidaListenerTest`.

### 2.3 Infrastructure (`mekano-infrastructure/src/test`)

| Teste de origem | Destino no Supplies | Observação |
|---|---|---|
| `RequisicaoCompraRepositoryImplTest` | `supplies-infrastructure` | Migrar integralmente |
| `NfEntradaRepositoryImplTest` | `supplies-infrastructure` | Adaptar para status/cancelamento |
| `PecaRepositoryImplTest` | `supplies-infrastructure` | Migrar **somente as partes de estoque** para `EstoqueRepositoryImplTest`/`MovimentoEstoqueRepositoryImplTest` |
| `EstoqueMinimoObserverTest` | `supplies-infrastructure` | Adaptar para o fluxo local de estoque mínimo (se incluído) |
| `AuditoriaListenerTest` | `supplies-infrastructure` | Migrar integralmente |
| `AuditoriaListenerIntegrationTest` | `supplies-infrastructure` | Migrar integralmente |
| `AuditoriaOrigemTest` | `supplies-infrastructure` | Migrar integralmente |

**Não migrar:** `ClienteRepositoryImplTest`, `VeiculoRepositoryImplTest`, `ServicoRepositoryImplTest`, `OrcamentoRepositoryImplTest`, `OrdemDeServicoRepositoryImplTest`, `SlaExpiryJobTest`, `PecaOrcamentoObserverTest`, `WhatsApp*`, `Pagamento*`, `OS*`, `RefreshToken*`, `User*`.

### 2.4 REST (`mekano-rest/src/test`)

| Teste de origem | Destino no Supplies | Observação |
|---|---|---|
| `RequisicaoCompraResourceTest` | `supplies-rest` | Adaptar path para `/api/v4` |
| `NfEntradaResourceTest` | `supplies-rest` | Adaptar path e incluir cancelamento |
| `PecaResourceTest` | `supplies-rest` | Migrar **somente as partes de estoque** para `EstoqueResourceTest` |
| `AlertaResourceTest` | `supplies-rest` | Adaptar para `GET /api/v4/internal/estoque/abaixo-minimo` |
| `FaultToleranceTest` | `supplies-rest` | Migrar apenas cenários de requisição/NF/estoque |
| `AuditoriaAuditFieldsTest` | `supplies-rest` | Adaptar entidades do Supplies |

**Não migrar:** `ClienteResourceTest`, `VeiculoResourceTest`, `VeiculoGetResourceTest`, `ServicoResourceTest`, `Orcamento*`, `OrdemDeServico*`, `Pagamento*`, `AdminUser*`, `WebhookEvolution*`, `LiberadoParaExecucaoTest`, `OsAuditResourceTest`, `ObservabilityEndpointsTest` (recriar se necessário), `ClasspathDiagnosticTest`.

---

## 3. Testes novos obrigatórios

- [x] Concorrência:
  - dois `DEBITO` simultâneos não podem deixar saldo negativo;
  - duas `RESERVA` simultâneas não podem perder atualização.
- [x] Idempotência:
  - mesma `idempotency_key` duas vezes → um único movimento;
  - `idempotente=true` na segunda chamada.
- [x] NF + estoque:
  - falha ao salvar NF → estoque não é creditado;
  - falha ao creditar estoque → NF não é salva;
  - cancelamento com saldo insuficiente → rollback e NF `ATIVA`.
- [x] Contrato do Registry:
  - batch com peças encontradas/não encontradas;
  - peça inativa;
  - timeout/5xx → `503`.
- [x] Seed:
  - estoque inicial das duas peças.

---

## 4. Migração do Postman

Origem: `../Mekano-API/newman/Mekano_API_V2.0.postman_collection.json`.

Destino: `docs/postman/Mekano-Supplies.postman_collection.json` (coleção e
environment já criados; ver §6).

Passos executados:

1. Copiar a coleção de origem.
2. Manter apenas as requisições de:
   - requisição de compra;
   - NF de entrada;
   - estoque interno;
   - consulta de peças via Registry (batch), se necessário para o fluxo.
3. Remover requisições de clientes, veículos, serviços, OS, orçamento, pagamento, WhatsApp e auth.
4. Alterar a `baseUrl` para `http://localhost:8082/api/v4`.
5. Criar variável `registryUrl = http://localhost:8081/api/v4`.
6. Atualizar variáveis:
   - `peca1Uuid = 55555555-5555-5555-5555-555555555555`
   - `peca2Uuid = 66666666-6666-6666-6666-666666666666`
7. Criar environment `Mekano Supplies Local`.
8. Fluxo E2E:
   - criar requisição de `PEA-001` qtd 5;
   - enviar;
   - receber;
   - registrar NF;
   - consultar estoque (10 → 15);
   - cancelar NF;
   - consultar estoque (15 → 10).
9. Validar a coleção com os dois serviços no ar.
10. Documentar no README e em `docs/06-operacao-local.md`.

---

## 5. CI e cobertura

- Workflow: `.github/workflows/ci.yml`.
- Build Java: `./mvnw -B -ntp verify` (H2 em memória; não exercita migrations).
- Testes funcionais: o workflow faz checkout também do repositório Mekano-Registry, sobe os dois stacks com Docker Compose (`--wait`) e executa Newman:

```bash
newman run docs/postman/Mekano-Supplies.postman_collection.json \
  -e docs/postman/Mekano-Supplies.local.postman_environment.json \
  --env-var "baseUrl=http://localhost:8082/api/v4" \
  --env-var "registryUrl=http://localhost:8081/api/v4" \
  --reporters cli,junit \
  --reporter-junit-export newman/report.xml
```

- O `supplies-api` dentro do Compose usa `REGISTRY_URL=http://host.docker.internal:8081` (já declarado `extra_hosts: host-gateway` no `docker-compose.yml`); o Newman na host usa `localhost:8081`.
- Falha de teste Java ou Newman quebra o build. PRs de forks e dependabot pulam apenas o passo Newman.
- JaCoCo configurado no POM pai; cobertura mínima sugerida: domínio/application 80% de linhas, infrastructure/rest conforme viabilidade.
- Migrations V1–V6 e seed são validados de fato no PostgreSQL/Docker; os testes `verify` usam H2 com `drop-and-create` e Flyway desligado.

---

## 6. Status Sprint 5 (executado nesta branch)

- [x] Testes de dominio adaptados/migrados para o escopo Supplies: `RequisicaoCompraTest`, `NfEntradaTest`, `ItemRequisicaoCompraTest`, `EstoqueTest`, `MovimentoEstoqueTest`. (`PecaTest`/`DomainRecordsTest` do monolito nao se aplicam diretamente pois o catalogo e externo no Registry; comportamento de estoque coberto em `EstoqueTest`/`MovimentoEstoqueTest`.)
- [x] Testes de application adaptados: `RequisicaoCompraServiceTest`, `NfEntradaServiceTest`, `EstoqueServiceTest` (transicoes, NF+estoque, idempotencia, conflitos, rollback).
- [x] Testes de infrastructure: `RequisicaoCompraRepositoryImplTest`, `NfEntradaRepositoryImplTest`, `EstoqueRepositoryImplTest`, `MovimentoEstoqueRepositoryImplTest`, `RegistryPecaCatalogAdapterTest`, `MigrationSmokeTest`.
- [x] Testes REST: `RequisicaoCompraResourceTest`, `NfEntradaResourceTest`, `EstoqueResourceTest` com paths `/api/v4`, Problem Details e cenarios de concorrencia/idempotencia.
- [ ] Auditoria/FaultTolerance do monolito: **nao migrados** porque o Supplies nao possui infraestrutura de auditoria (`AuditoriaListener/Origem/Context`) nem anotacoes de Fault Tolerance equivalentes; registrar gap explicito se/quando essas capacidades entrarem no servico.
- [x] Postman Supplies criado em `docs/postman/Mekano-Supplies.postman_collection.json` com environment local, variaveis `baseUrl`, `registryUrl`, `peca1Uuid`, `peca2Uuid`, fluxo E2E NF+estoque (10->15->10).
- [x] CI executa `./mvnw -B -ntp verify`, sobe Registry+Supplies e roda Newman, publicando JaCoCo e `newman/report.xml`.
- [x] Validacao final em 2026-11-29: `./mvnw -B verify` verde (118 testes, 0 falhas) e Newman verde (22 requisições, 17 asserções, 0 falhas) com Registry+Supplies no ar.

> Limite dos testes automatizados: `supplies-*/src/test/resources/application.properties` usa H2 em memória com `MODE=PostgreSQL`, `flyway.migrate-at-start=false` e `drop-and-create`. `MigrationSmokeTest` aplica as migrations manualmente; o banco real é exercitado no CI/Compose pelo Newman.

## 7. Criterios de aceite da branch final

- [x] Testes migrados e automatizados no escopo do Supplies.
- [x] Validacao final da suíte completa (`./mvnw -B verify`) com todos os testes verdes (118/0 em 2026-11-29).
- [x] Nenhum teste de dominio fora do escopo do Supplies.
- [x] Paths `/api/v4` em todos os testes REST.
- [x] Postman do Supplies executavel com os dois servicos e o seed.
- [x] Testes de concorrencia e idempotencia verdes.
- [x] CI rodando a suite completa.
- [x] Cobertura configurada.
- [x] Documentacao atualizada.
- [x] PR `test/sprint-5-testes-e-postman -> main` mergeado apos o Sprint 4 (PR #6).
