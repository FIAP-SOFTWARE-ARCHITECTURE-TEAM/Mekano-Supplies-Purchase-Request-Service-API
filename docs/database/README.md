# Mekano-Supplies-DataBase

**Infraestrutura do banco de dados do microsserviço Supplies**: Terraform +
Amazon RDS PostgreSQL 16, provisionado de forma **independente** dos demais
bancos do projeto Mekano.

Este repositório segue o mesmo padrão do
[Mekano-Infrastructure-Database](https://github.com/FIAP-SOFTWARE-ARCHITECTURE-TEAM/Mekano-Infrastructure-Database):
**um `.tf` por recurso, sem módulos, backend S3 + lock DynamoDB e bootstrap
separado com state local, CI manual via OIDC**.

> 📖 **Para implantar ou operar, siga o [Runbook](docs/RUNBOOK.md)** e o
> checklist de **[Passos Manuais](docs/PASSOS-MANUAIS.md)** (credenciais,
> OIDC, secrets do GitHub).

## Objetivo

Na Fase 4 o monólito foi separado em microsserviços e cada serviço passou a ter
**seu próprio banco e sua própria infraestrutura**. Este repositório provisiona
exclusivamente:

- a instância **RDS PostgreSQL 16** do Supplies (`mekano-supplies-<env>`);
- o **DB subnet group**, o **parameter group** e o **Security Group** do banco;
- o **backend do Terraform** (bucket S3 + tabela de lock DynamoDB);
- a **role OIDC** usada pelo GitHub Actions.

Derrubar este stack (`terraform destroy`) remove apenas os recursos do Supplies.
Nenhum outro banco, subnet do EKS ou recurso do monólito é afetado.

## Status

| Etapa | Situação |
|---|---|
| Estrutura Terraform + CI + documentação | ✅ criada |
| Bootstrap (bucket de state + lock DynamoDB + role OIDC) | ⏳ executar — `docs/PASSOS-MANUAIS.md` |
| RDS PostgreSQL 16 no ar (`mekano-supplies-dev`) | ⏳ executar |
| Integração com a VPC compartilhada do Mekano-Infrastructure-K8s | ⏳ requer a VPC existente |

## Arquitetura

```
┌─ conta AWS do projeto · us-east-1 ─────────────────────────────────────────┐
│                                                                            │
│  VPC Mekano 10.20.0.0/16  (criada pelo Mekano-Infrastructure-K8s)          │
│  ├── EKS / pods dos microsserviços                                         │
│  ├── subnets privadas do EKS (usadas também pelo RDS)                      │
│  └── RDS PostgreSQL 16 do Supplies (privado, db.t4g.micro, gp3 20→100 GiB) │
│       ├── db_name: mekano_supplies                                          │
│       ├── usuário: mekano_supplies                                          │
│       └── SG: TCP 5432 do SG dos nodes do EKS (ou do CIDR da VPC)          │
│                                                                            │
│  Não há VPC própria, VPC Peering nem subnets dedicadas neste repositório.  │
└────────────────────────────────────────────────────────────────────────────┘
```

- **Rede compartilhada, banco isolado**: o RDS usa as subnets privadas do EKS
  na VPC compartilhada (`Project=mekano`, `Environment=<env>`), mas tem
  instância, credenciais, SG, subnet group e parameter group próprios.
- **Privacidade**: `publicly_accessible = false`; o banco não tem IP público.
- **Isolamento de credenciais**: usuário e senha são exclusivos deste banco.
  **Nunca reutilize a senha de outro microsserviço.**
- **Estado**: backend S3 (`mekano-supplies-tfstate`, key
  `mekano-supplies/terraform.tfstate`) + lock DynamoDB
  (`mekano-supplies-tflock`), criados por `terraform/bootstrap/` (state local,
  sobrevive ao destroy).

## Parâmetros do RDS

| Parâmetro | Valor |
|---|---|
| Engine | PostgreSQL 16 (`postgres16` family) |
| Instância | `db.t4g.micro` (variável `db_instance_class`) |
| Armazenamento | gp3 20 GiB, autoscaling até 100 GiB, criptografado |
| Identificador / DB / usuário | `mekano-supplies-<env>` / `mekano_supplies` / `mekano_supplies` |
| Porta | 5432 |
| Backup | 0 dias nesta conta (**free tier não permite backups automáticos**); variável `db_backup_retention_period` = 7 em contas pagas. Janela 01:00–02:00 UTC; manutenção mon 03:00–04:00 |
| Multi-AZ | não (variável `db_multi_az`) |
| Senha | via `TF_VAR_db_password` (sensitive, ≥ 12 chars), exclusiva deste banco — local em `terraform/.secrets/db_password.txt` (gitignored) |
| Proteções | `deletion_protection` e snapshot final somente em `prod` |
| Logs | CloudWatch: `postgresql`, `upgrade` |

## Estrutura

```
docs/
├── RUNBOOK.md                 # implantação e operação passo a passo
└── PASSOS-MANUAIS.md          # checklist do que só o humano pode fazer
terraform/
├── bootstrap/                 # state local: S3 state + DynamoDB lock + role OIDC
├── versions.tf                # backend S3 vazio (config via backend.hcl)
├── backend.hcl                # bucket/key/region/dynamodb do state
├── providers.tf               # região + default_tags
├── locals.tf                  # name_prefix + tags padrão
├── variables.tf               # todas com default + description
├── data.tf                    # descobre a VPC e as subnets privadas do EKS
├── security_groups.tf         # SG do RDS: 5432 do SG do EKS (ou da VPC)
├── rds.tf                     # DB subnet group + parameter group + db_instance
└── outputs.tf                 # db_endpoint, jdbc_url, vpc_id, sg id...
.github/workflows/
└── terraform.yml              # plan/apply/destroy manual via OIDC (Terraform 1.9.8)
```

## Tecnologias

| Camada | Tecnologia |
|--------|------------|
| IaC | Terraform (CI 1.9.8, backend S3 + lock DynamoDB) |
| Provider AWS | `~> 5.0` (OIDC — sem chaves estáticas) |
| Banco | Amazon RDS PostgreSQL 16 (`db.t4g.micro`, gp3 20→100 GiB) |
| Rede | VPC compartilhada do Mekano-Infrastructure-K8s, subnets privadas do EKS |
| Acesso | SG com ingress 5432 apenas do SG dos nodes do EKS (fallback: CIDR da VPC) |

## Uso rápido (quem já tem credenciais da conta AWS)

```powershell
cd terraform
cp terraform.tfvars.example terraform.tfvars      # ajuste conforme necessário
$env:TF_VAR_db_password = "<senha-exclusiva-min-12-caracteres>"
terraform init -backend-config=backend.hcl
terraform plan
terraform apply
terraform output jdbc_url
```

> O primeiro uso exige o bootstrap e os secrets do GitHub. Siga
> `docs/PASSOS-MANUAIS.md` na ordem.

## Consumo pelo microsserviço Supplies

O workflow publica o endpoint validado em `/mekano/supplies/db/endpoint`
(AWS Systems Manager Parameter Store). No deploy do serviço, configure:

```text
SUPPLIES_DB_HOST=<endpoint>
SUPPLIES_DB_PORT=5432
SUPPLIES_DB_NAME=mekano_supplies
SUPPLIES_DB_USER=mekano_supplies
SUPPLIES_DB_PASSWORD=<senha-exclusiva-do-Supplies>
```

> Os defaults de `application.properties` do serviço usam `localhost:5434` e o
> usuário `mekano` para o ambiente local; em AWS, sobrescreva as variáveis
> acima.

## Fora de escopo

- Deploy do microsserviço Supplies (K8s/deploy) — repositório do serviço.
- Migração de dados do monólito — `pg_dump`/`pg_restore` quando houver dados.
- Criação de outros bancos (Supplies, OS, Billing, Execution) — cada um no seu
  repositório de dados.

## Referências

- Runbook completo: [docs/RUNBOOK.md](docs/RUNBOOK.md)
- Passos manuais: [docs/PASSOS-MANUAIS.md](docs/PASSOS-MANUAIS.md)
- Padrão de referência: `Mekano-Infrastructure-Database/terraform/`
