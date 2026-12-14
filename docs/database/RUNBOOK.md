# Runbook — Mekano-Supplies-DataBase

Passo a passo para implantar e operar a infraestrutura do banco do
microsserviço **Supplies**, escrita para que outra pessoa consiga executar do
zero, sem conhecimento prévio do repositório.

> **Regra do projeto**: nada é commitado diretamente na `main`. Todo trabalho
> acontece em branch + Pull Request. Veja a Etapa 0.

> **Status**: o endpoint do RDS é dinâmico. Nunca reutilize endpoints copiados
> de execuções anteriores. O workflow publica o endpoint ativo em
> `/mekano/supplies/db/endpoint` (SSM Parameter Store) após validar o RDS.

---

## Visão geral

| Item | Valor |
|---|---|
| Conta AWS | a conta atual do projeto (troca planejada; nada no código depende do account ID) |
| Região | **us-east-1** |
| Backend S3 (state) | `mekano-supplies-tfstate` (key `mekano-supplies/terraform.tfstate`) |
| Lock | DynamoDB `mekano-supplies-tflock` |
| Role OIDC | `MekanoSuppliesDatabaseTerraformRole` |
| OIDC provider | `token.actions.githubusercontent.com` (criado pelo `Mekano-Infrastructure-K8s`/`mekano-shared-infra`) |
| VPC compartilhada | `10.20.0.0/16`, tags `Project=mekano`, `Environment=dev` |
| RDS | `mekano-supplies-dev` — PostgreSQL 16, `db.t4g.micro`, gp3 20 GiB |
| Database / usuário | `mekano_supplies` / `mekano_supplies` (exclusivos deste banco) |
| Senha | exclusiva deste banco, via `TF_VAR_db_password` |

> ⚠️ **Isolamento de credenciais**: este banco tem login **e** senha próprios.
> Não reutilize a senha de nenhum outro repositório de banco (`*-DataBase`).
> A senha local fica em `terraform/.secrets/db_password.txt` (gitignored).

---

## Etapa 0 — Branch e Pull Request

A `main` é protegida. Para qualquer alteração:

```powershell
git checkout main
git pull
git checkout -b feat/<assunto>
# ... alterações ...
git add .
git commit -m "feat: <assunto>"
git push -u origin feat/<assunto>
```

Abra o PR no GitHub, revise e faça merge. Depois volte para a `main`:

```powershell
git checkout main
git pull
```

---

## Etapa 1 — Pré-requisitos no computador

### 1.1 AWS CLI v2

<https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html>

```powershell
aws --version    # deve mostrar aws-cli/2.x
```

### 1.2 Terraform

<https://developer.hashicorp.com/terraform/downloads> (versão ≥ 1.5; a CI usa 1.9.8).

```powershell
terraform version
```

### 1.3 Credenciais AWS

A conta será trocada futuramente; nada no código assume o account ID atual.
Confira o perfil em uso:

```powershell
aws configure list
aws sts get-caller-identity
```

Se precisar criar uma access key: console AWS → **IAM → Users → seu usuário →
Security credentials → Create access key → Command Line Interface (CLI)**.
Baixe o CSV (a secret aparece uma única vez) e rode `aws configure`.

> As credenciais ficam em `C:\Users\<usuario>\.aws\credentials`, **fora** do
> repositório. No GitHub Actions a autenticação é por **OIDC** (sem access keys).

### 1.4 Ferramentas auxiliares

- `git`
- `psql` (opcional, para acesso administrativo ao banco)

---

## Etapa 2 — Confirmar a VPC compartilhada

Este repositório **não cria VPC nem subnets**. Ele descobre:

- a VPC com tags `Project=mekano` e `Environment=dev`;
- as subnets privadas do EKS com a tag `kubernetes.io/role/internal-elb=1`.

Confirme no console ou via CLI:

```powershell
aws ec2 describe-vpcs --filters "Name=tag:Project,Values=mekano" "Name=tag:Environment,Values=dev" --query "Vpcs[].{VpcId:VpcId,Cidr:CidrBlock,Tags:Tags}"
```

Se a VPC não existir, aplique primeiro o `Mekano-Infrastructure-K8s`.

Opcional (recomendado) — restrinja o SG do RDS ao SG dos nodes do EKS:

```powershell
# no repositório Mekano-Infrastructure-K8s
cd terraform
terraform output -raw node_security_group_id
```

Copie o valor para `eks_nodes_security_group_id` em
`terraform/terraform.tfvars`. Se deixar vazio, a porta 5432 é liberada para o
CIDR inteiro da VPC (comportamento do projeto de referência).

---

## Etapa 3 — Bootstrap (S3 + DynamoDB + role OIDC)

O bootstrap usa **state local** e não pode ser destruído pelo stack principal.

1. Crie os arquivos locais a partir dos exemplos:

   ```powershell
   cd terraform\bootstrap
   cp terraform.tfvars.example terraform.tfvars
   ```

2. Edite `terraform.tfvars`:

   ```hcl
   aws_region        = "us-east-1"
   state_bucket_name = "mekano-supplies-tfstate"
   lock_table_name   = "mekano-supplies-tflock"
   ```

   > `github_oidc_subject` é **obrigatório** e não tem default seguro. Ele será
   > preenchido na Etapa 5, depois de descobrir o valor real do repositório.

3. Aplique **somente** o backend nesta primeira passada (o RDS ainda não é
   criado aqui). Se o `github_oidc_subject` ainda não existir, o Terraform vai
   falhar de propósito — pule para a Etapa 4 e volte.

   ```powershell
   terraform init
   terraform apply
   ```

4. Anote o output `terraform_role_arn`. Ele terá o formato:

   ```text
   arn:aws:iam::<ACCOUNT_ID>:role/MekanoSuppliesDatabaseTerraformRole
   ```

> O bucket S3 é global. Se `mekano-supplies-tfstate` já estiver em uso, escolha
> outro nome aqui **e** atualize `terraform/backend.hcl` na Etapa 6.

---

## Etapa 4 — Descobrir o GitHub OIDC subject (`sub`)

A trust policy só aceita o repositório exato (proteção anti-replay).

1. Publique a branch e abra o PR (Etapa 0) — o workflow é manual.
2. No GitHub: **Actions → Terraform - Mekano Supplies Database → Run workflow**
   → action `plan`.
3. O run **falhará** no passo de credenciais (a role ainda não existe ou o
   secret não está cadastrado) — é esperado.
4. Abra o log do passo **"Debug OIDC claims"** e copie o valor de `sub`:

   ```text
   repo:<owner_id>@<owner>/<repo_id>@<repo>:ref:refs/heads/main
   ```

   Os IDs numéricos são proteção anti-replay do GitHub.

---

## Etapa 5 — Completar o bootstrap (criar a role OIDC)

1. Edite `terraform/bootstrap/terraform.tfvars`:

   ```hcl
   github_oidc_subject = "repo:<owner_id>@<owner>/<repo_id>@<repo>:ref:refs/heads/main"
   ```

2. Rode:

   ```powershell
   cd terraform\bootstrap
   terraform apply
   ```

3. Confirme no console **IAM → Roles** que
   `MekanoSuppliesDatabaseTerraformRole` existe e que a trust policy contém o
   `sub` copiado.

> Se você aplicar com um `sub` errado, o workflow continuará falhando com
> `Not authorized to perform sts:AssumeRoleWithWebIdentity`. Corrija o tfvars e
> rode `terraform apply` novamente.

---

## Etapa 6 — Configurar o backend remoto e o tfvars principal

1. `terraform/backend.hcl` já aponta para:

   ```hcl
   bucket         = "mekano-supplies-tfstate"
   key            = "mekano-supplies/terraform.tfstate"
   region         = "us-east-1"
   dynamodb_table = "mekano-supplies-tflock"
   encrypt        = true
   ```

   Ajuste se você mudou os nomes no bootstrap.

2. Crie o tfvars local:

   ```powershell
   cd ..        # volta para terraform/
   cp terraform.tfvars.example terraform.tfvars
   ```

3. Gere uma senha **exclusiva** para o Supplies (não reutilize de outro banco):

   ```powershell
   # PowerShell
   $bytes = New-Object byte[] 24
   [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
   $password = [Convert]::ToBase64String($bytes)
   New-Item -ItemType Directory -Force .secrets | Out-Null
   Set-Content -Path .secrets\db_password.txt -Value $password -NoNewline
   ```

   Ou com OpenSSL:

   ```bash
   mkdir -p .secrets && openssl rand -base64 24 > .secrets/db_password.txt
   ```

4. Exporte a senha na sessão:

   ```powershell
   $env:TF_VAR_db_password = Get-Content .secrets\db_password.txt -Raw
   ```

   `terraform.tfvars` e `.secrets/` são gitignored — **nunca** commite.

---

## Etapa 7 — Cadastrar os secrets no GitHub Actions

No repositório do GitHub: **Settings → Secrets and variables → Actions →
Repository secrets → New repository secret**.

| Secret | Valor |
|---|---|
| `AWS_TERRAFORM_ROLE_TO_ASSUME` | ARN do output `terraform_role_arn` da Etapa 5 |
| `TF_VAR_DB_PASSWORD` | **a mesma senha exclusiva** salva em `terraform/.secrets/db_password.txt` |

Regras:

- **Nunca** cadastre access keys da AWS nesses secrets.
- `TF_VAR_DB_PASSWORD` é específico deste repositório. O secret de mesmo nome
  no repositório do Supplies terá outra senha.
- Não há `EXPECTED_ACCOUNT_ID` hardcoded: o workflow deriva conta e role do
  próprio ARN em `AWS_TERRAFORM_ROLE_TO_ASSUME`.

---

## Etapa 8 — Rodar o Terraform via GitHub Actions

1. **Actions → Terraform - Mekano Supplies Database → Run workflow**.
2. `plan` primeiro. Espere ver a criação de:
   - `aws_security_group.rds`;
   - `aws_db_subnet_group.database`;
   - `aws_db_parameter_group.database`;
   - `aws_db_instance.database`.
3. Rode `apply` quando o plano estiver correto.
4. O apply valida o RDS (`available`, endpoint igual ao do Terraform, VPC
   correta) e publica `/mekano/supplies/db/endpoint`.
5. `destroy` exige digitar `destroy` no campo de confirmação. Ele destrói
   apenas os recursos deste repositório; a VPC e as subnets do EKS **não** são
   deste stack e permanecem intactas.

Ajustes locais também funcionam:

```powershell
cd terraform
terraform init -backend-config=backend.hcl
terraform plan
terraform apply
```

---

## Etapa 9 — Consumo pelo microsserviço Supplies

Obtenha o endpoint:

```powershell
terraform output -raw db_endpoint
terraform output -raw jdbc_url
# ou
aws ssm get-parameter --name /mekano/supplies/db/endpoint --query Parameter.Value --output text
```

No deploy do serviço (K8s), configure:

```text
SUPPLIES_DB_HOST=<endpoint>
SUPPLIES_DB_PORT=5432
SUPPLIES_DB_NAME=mekano_supplies
SUPPLIES_DB_USER=mekano_supplies
SUPPLIES_DB_PASSWORD=<senha-exclusiva-do-Supplies>
```

A senha deve vir de um Secret do Kubernetes (ou Secrets Manager), nunca do
código. O serviço roda no EKS, na mesma VPC, então usa a rota `local` da VPC —
não há peering.

### Acesso administrativo pontual

O RDS é `publicly_accessible = false`. Adicionar um IP público em
`db_allowed_cidrs` **não** torna o banco acessível pela internet. Use um caminho
privado (VPN, bastion/SSM ou um pod dentro da VPC) e remova regras temporárias
depois do uso.

---

## Etapa 10 — Operação

### Rotacionar a senha do banco

```powershell
cd terraform
# gere uma nova senha exclusiva e atualize .secrets/db_password.txt
$env:TF_VAR_db_password = Get-Content .secrets\db_password.txt -Raw
terraform apply -auto-approve
```

Depois atualize `TF_VAR_DB_PASSWORD` no GitHub e o Secret do Kubernetes do
serviço. O RDS aplica a mudança conforme `db_apply_immediately`.

### Custos estimados

- `db.t4g.micro`: elegível ao free tier (750 h/mês) + 20 GiB de storage.
- S3 (state) e DynamoDB (lock): centavos/mês.
- Fora do free tier: ~US$ 12–15/mês por instância `db.t4g.micro`.

### Destruir tudo

- Via Actions: `destroy` com confirmação `destroy`.
- Local: `cd terraform && terraform destroy` (com `TF_VAR_db_password` exportado).
- O bootstrap (bucket, lock e role OIDC) **não** é destruído por esse fluxo.

---

## Etapa 11 — Troca futura de conta AWS

Nada no código assume o account ID atual. Para migrar:

1. Na nova conta, crie/confirme o provider OIDC
   `token.actions.githubusercontent.com` (o `Mekano-Infrastructure-K8s` cria).
2. Rode o bootstrap novamente na nova conta (bucket, lock e role OIDC).
   Se o nome do bucket estiver ocupado globalmente, escolha outro e atualize
   `terraform/backend.hcl`.
3. Atualize o secret `AWS_TERRAFORM_ROLE_TO_ASSUME` com o novo ARN.
4. Mantenha o mesmo `TF_VAR_db_password` ou rotacione (recomendado rotacionar).
5. Rode `plan`/`apply` na nova conta e atualize o endpoint no deploy do serviço.
6. Garanta que a VPC compartilhada exista na nova conta **antes** do apply.

---

## Solução de problemas

| Erro / sintoma | Causa e solução |
|---|---|
| `CredentialsProviderError` no workflow | Secret `AWS_TERRAFORM_ROLE_TO_ASSUME` ausente ou trust policy com `sub` diferente — refaça Etapas 4–7 e confira o log "Debug OIDC claims" |
| `Not authorized to perform sts:AssumeRoleWithWebIdentity` | `github_oidc_subject` no bootstrap não bate com o `sub` real do repo/branch |
| `No value for required variable github_oidc_subject` | Preencha o tfvars do bootstrap com o valor real antes do apply |
| `FreeTierRestrictionError` no RDS | Conta free tier não permite `backup_retention_period > 0` — mantenha `0` |
| `backup window and maintenance window must not overlap` | Janelas precisam ser disjuntas: backup 01:00–02:00, manutenção mon 03:00–04:00 |
| `no matching subnet found` / subnet vazia | A VPC não existe, não tem as tags `Project=mekano`/`Environment=dev`, ou as subnets privadas não têm `kubernetes.io/role/internal-elb=1` |
| `InvalidSubnet` / `DBSubnetGroupDoesNotCoverEnoughAZs` | As subnets privadas descobertas não cobrem 2 AZs — confira o `Mekano-Infrastructure-K8s` |
| `Error acquiring the state lock` | Outro apply em andamento; aguarde ou investigue `mekano-supplies-tflock` |
| `Bucket already exists` no bootstrap | Bucket S3 é global — escolha outro nome e atualize `backend.hcl` |
| Conexão ao RDS timeout | Confirme que o cliente está na VPC e que o SG permite 5432 a partir do SG do EKS/CIDR da VPC |
| `dynamodb_table is deprecated` no init | Aviso do Terraform ≥ 1.11; inofensivo (a CI usa 1.9.8) |
