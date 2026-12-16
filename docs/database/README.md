# Mekano Supplies Database

Infraestrutura Terraform do RDS PostgreSQL 16 do microsserviço **Supplies**, provisionada de forma independente dos demais bancos do projeto Mekano.

## Arquitetura

- **Conta AWS:** `763500144003`, região `us-east-1`.
- **Rede compartilhada:** VPC `mekano-vpc` e subnets privadas criadas pelo `mekano-shared-infra` (stack `10-network`). O RDS não cria VPC/subnets próprias.
- **Banco:** RDS PostgreSQL 16 privado, `db.t4g.micro`, gp3 20 GiB, criptografado, Single-AZ.
- **Credenciais:** geradas pelo Terraform e armazenadas no AWS Secrets Manager em `mekano/prod/mekano-supplies/db`.
- **State:** backend S3 compartilhado `mekano-terraform-state-us-east-1`, key `services/supplies-service/prod/database/terraform.tfstate`, lock nativo S3 (`use_lockfile = true`).
- **CI/CD:** workflow manual `.github/workflows/infra-database.yml` com `plan`, `apply` e `destroy`, autenticação OIDC pela role `mekano-github-actions-infra`.
- **Ambiente:** somente `prod` (contexto acadêmico, custo mínimo).

## Estrutura

```text
terraform/
├── database/                  # stack ativo do banco
│   ├── backend.hcl.example
│   ├── data.tf
│   ├── outputs.tf
│   ├── providers.tf
│   ├── rds.tf
│   ├── terraform.tfvars.example
│   ├── variables.tf
│   └── .terraform.lock.hcl
└── app/                       # IRSA e acesso ao secret do banco (stack da aplicação)

.github/workflows/
└── infra-database.yml

docs/database/
├── README.md
├── RUNBOOK.md
├── PASSOS-MANUAIS.md
└── VARIAVEIS.md               # onde armazenar cada variável/segredo
```

## Recursos provisionados

- `aws_db_subnet_group` nas subnets privadas da VPC compartilhada.
- `aws_security_group` do RDS com ingress 5432 apenas do SG dos nodes do EKS ou, como fallback, do CIDR da VPC.
- `aws_db_instance` PostgreSQL 16 (`mekano-supplies-prod-db`).
- `aws_secretsmanager_secret` e `aws_secretsmanager_secret_version` com as credenciais e `jdbc_url`.

## Configuração de custo mínimo

| Parâmetro | Valor |
|---|---|
| Instância | `db.t4g.micro` |
| Multi-AZ | `false` |
| Armazenamento | 20 GiB gp3 (autoscaling até 100 GiB, sem custo até crescer) |
| Backup automático | `0` dias (acadêmico) |
| Snapshot final no destroy | `true` (pulado) |
| Deletion protection | `true` (workflow de destroy desabilita antes) |
| Performance Insights / logs extras | desabilitados |

## Documentação relacionada

- [VARIAVEIS.md](VARIAVEIS.md) — onde cadastrar cada variável e segredo.
- [RUNBOOK.md](RUNBOOK.md) — operação passo a passo.
- [PASSOS-MANUAIS.md](PASSOS-MANUAIS.md) — checklist de pré-requisitos e execução.

## Fora de escopo

- Deploy da aplicação Supplies/EKS (próxima etapa).
- Criação de outros bancos de dados.
- Criação da VPC compartilhada — pertence ao `mekano-shared-infra`.
