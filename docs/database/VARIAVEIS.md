# Onde armazenar cada variável — Mekano Supplies Database

Guia único para saber onde fica cada configuração/segredo do stack `terraform/database`.

Regra de ouro: **segredo de banco não vai para o GitHub, `.env`, `terraform.tfvars` nem para o repositório.** A senha é gerada pelo Terraform e fica no AWS Secrets Manager.

---

## 1. Resumo por tipo

| Tipo de informação | Onde armazenar | Nunca armazenar em |
|---|---|---|
| Credenciais AWS locais | Perfil `mekano-v4` em `~/.aws/credentials` / `~/.aws/config` | `.env`, GitHub, arquivos do projeto |
| Variáveis não sensíveis do Terraform no CI | GitHub → Actions → **Variables** | — |
| Configuração local do Terraform | `terraform/database/terraform.tfvars` e `terraform/database/backend.hcl` (ambos gitignored) | Git |
| Senha do banco PostgreSQL | AWS Secrets Manager (`mekano/prod/mekano-supplies/db`) | GitHub, `.env`, tfvars, docs |
| State do Terraform | S3 `mekano-terraform-state-us-east-1` (criptografado/privado) | Git, disco local como fonte de verdade |
| Variáveis do Docker Compose local | `.env` local (gitignored), apenas banco local em `localhost:5434` | Credenciais AWS ou banco de produção |
| Segredos antigos | Remover do GitHub | — |

---

## 2. Mapa completo das variáveis

| Nome | Onde fica | Sensível? | Valor / observação |
|---|---|---|---|
| `AWS_PROFILE` | Variável de ambiente do terminal local | Não | `mekano-v4`. Use apenas localmente: `$env:AWS_PROFILE = "mekano-v4"`. |
| `AWS_ROLE_ARN` | GitHub → Settings → Secrets and variables → Actions → **Variables** | Não | `arn:aws:iam::763500144003:role/mekano-github-actions-infra` |
| `AWS_REGION` | GitHub → Actions → Variables (opcional) | Não | Default do workflow: `us-east-1` |
| `TF_STATE_BUCKET` | GitHub → Actions → Variables (opcional) | Não | Default do workflow: `mekano-terraform-state-us-east-1` |
| `VPC_NAME` | GitHub → Actions → Variables (opcional) | Não | Default do workflow: `mekano-vpc` |
| `EKS_NODES_SECURITY_GROUP_ID` | GitHub → Actions → Variables (opcional) | Não | Default vazio (usa CIDR da VPC). Quando o EKS existir, informe o output `node_security_group_id`. |
| `TF_VAR_db_password` | **Não existe mais** | — | Remover o secret antigo do GitHub. A senha é gerada pelo Terraform. |
| `AWS_TERRAFORM_ROLE_TO_ASSUME` | **Não existe mais** | — | Remover o secret antigo do GitHub. Substituído por `AWS_ROLE_ARN`. |
| `terraform.tfvars` | `terraform/database/terraform.tfvars` local, gitignored | Não deve conter segredos | Opcional. Os defaults do código já cobrem o ambiente `prod`. |
| `backend.hcl` | `terraform/database/backend.hcl` local, gitignored | Não | Opcional para uso local; copie de `backend.hcl.example`. No CI o workflow monta o backend via `-backend-config`. |
| Credenciais do banco | AWS Secrets Manager | Sim | Secret `mekano/prod/mekano-supplies/db` com `username`, `password`, `dbname`, `host`, `port`, `jdbc_url`. |
| Variáveis do app local | `.env` local, gitignored | Apenas desenvolvimento local | `SUPPLIES_DB_HOST`, `SUPPLIES_DB_PORT`, `SUPPLIES_DB_NAME`, `SUPPLIES_DB_USER`, `SUPPLIES_DB_PASSWORD` do Docker Compose. |

---

## 3. Como cadastrar no GitHub (Mekano-Supplies-Purchase-Request-Service-API)

1. Abra o repositório no GitHub.
2. Vá em **Settings → Secrets and variables → Actions**.
3. Na aba **Variables**, clique em **New repository variable** e cadastre:

| Name | Value |
|---|---|
| `AWS_ROLE_ARN` | `arn:aws:iam::763500144003:role/mekano-github-actions-infra` |

As variáveis opcionais (`AWS_REGION`, `TF_STATE_BUCKET`, `VPC_NAME`, `EKS_NODES_SECURITY_GROUP_ID`) **não são necessárias**: o workflow já usa os defaults corretos (`us-east-1`, `mekano-terraform-state-us-east-1`, `mekano-vpc`, vazio).

4. Na aba **Secrets**, remova se existirem:
   - `TF_VAR_DB_PASSWORD`
   - `AWS_TERRAFORM_ROLE_TO_ASSUME`

Não cadastre `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` nem `AWS_SESSION_TOKEN`: o workflow usa OIDC.

---

## 4. Credenciais do banco no AWS Secrets Manager

O Terraform cria automaticamente:

```text
Secret: mekano/prod/mekano-supplies/db
JSON:
{
  "username": "mekano_supplies",
  "password": "<gerada pelo Terraform>",
  "dbname": "mekano_supplies",
  "host": "<endpoint do RDS>",
  "port": 5432,
  "jdbc_url": "jdbc:postgresql://<endpoint>:5432/mekano_supplies"
}
```

Consulta manual (não copiar o resultado para arquivos versionados):

```powershell
aws secretsmanager get-secret-value `
  --secret-id "mekano/prod/mekano-supplies/db" `
  --profile mekano-v4 `
  --region us-east-1 `
  --query SecretString --output text
```

O deploy do Supplies deve ler esse secret via AWS SDK/CLI com autenticação OIDC/IRSA e mapear para as variáveis que a aplicação usa:

```text
SUPPLIES_DB_HOST=<host>
SUPPLIES_DB_PORT=<port>
SUPPLIES_DB_NAME=mekano_supplies
SUPPLIES_DB_USER=mekano_supplies
SUPPLIES_DB_PASSWORD=<password>
```

Observação: o `application.properties` do Supplies usa `SUPPLIES_DB_HOST/PORT/NAME/USER/PASSWORD` (não `SUPPLIES_DB_URL`). O campo `jdbc_url` do secret fica disponível para ferramentas e migrações.

---

## 5. Uso local do Terraform

```powershell
$env:AWS_PROFILE = "mekano-v4"
Set-Location terraform/database

# Opcional: copiar configs locais (gitignored)
Copy-Item backend.hcl.example backend.hcl
Copy-Item terraform.tfvars.example terraform.tfvars

terraform init -backend-config=backend.hcl
terraform fmt -check -recursive
terraform validate
terraform plan
```

Para sobrescrever algo pontualmente, prefira variável de ambiente temporária:

```powershell
$env:TF_VAR_db_instance_class = "db.t4g.micro"
```

Nunca use `TF_VAR_db_password`: essa variável não existe no stack.

---

## 6. O que fica no repositório

Versionados:

- `terraform/database/*.tf`
- `terraform/database/terraform.tfvars.example`
- `terraform/database/backend.hcl.example`
- `terraform/database/.terraform.lock.hcl`
- `.github/workflows/infra-database.yml`
- documentação em `docs/database/`

Não versionados (gitignored):

- `terraform/database/terraform.tfvars`
- `terraform/database/backend.hcl`
- `terraform/database/.terraform/`
- `*.tfstate`, `*.tfplan`
- `.env`
- `.secrets/`
