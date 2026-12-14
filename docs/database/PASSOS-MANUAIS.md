# Passos manuais — Mekano-Supplies-DataBase

Checklist do que **só uma pessoa com acesso à conta AWS e ao GitHub** pode
fazer. Tudo que é código já está pronto neste repositório; os itens abaixo são
credenciais, bootstrap e execução.

> Legenda: `[ ]` pendente · `[x]` concluído
>
> Ordem recomendada: **1 → 2 → 3 → 4 → 5 → 6 → 7 → 8**. Os passos 4 e 5 têm
> dependência circular proposital (a role precisa do `sub` que só aparece no
> log de um run do workflow).

---

## 1. Publicar a branch e abrir o PR

- [ ] A branch de trabalho `feat/terraform-rds-infra` já foi criada localmente.
- [ ] Revise os arquivos e faça o commit:

  ```powershell
  cd C:\Users\giova\projetos\FIAP\Mekano-Supplies-DataBase
  git status
  git add .
  git commit -m "feat: infraestrutura Terraform do RDS do Supplies"
  git push -u origin feat/terraform-rds-infra
  ```

- [ ] Abra o Pull Request no GitHub e faça o merge **depois** de validar os
  passos 8 (o workflow só roda na branch padrão por causa do `sub`).

> Nada deve ser commitado direto na `main`.

---

## 2. Conferir credenciais e pré-requisitos locais

- [ ] AWS CLI v2 instalada (`aws --version`).
- [ ] Terraform ≥ 1.5 instalado (`terraform version`).
- [ ] Sessão AWS apontando para a conta correta:

  ```powershell
  aws sts get-caller-identity
  ```

- [ ] VPC compartilhada do Mekano existe com as tags `Project=mekano` e
  `Environment=dev`:

  ```powershell
  aws ec2 describe-vpcs ^
    --filters "Name=tag:Project,Values=mekano" "Name=tag:Environment,Values=dev" ^
    --query "Vpcs[].{VpcId:VpcId,Cidr:CidrBlock}"
  ```

- [ ] (Recomendado) Obter o SG dos nodes do EKS para restringir o banco:

  ```powershell
  cd C:\Users\giova\projetos\FIAP\Mekano-Infrastructure-K8s\terraform
  terraform output -raw node_security_group_id
  ```

- [ ] Anotar o valor — ele vai em `eks_nodes_security_group_id` no passo 3.

---

## 3. Criar os arquivos locais (gitignored) e a senha exclusiva

- [ ] Criar o tfvars do stack principal:

  ```powershell
  cd C:\Users\giova\projetos\FIAP\Mekano-Supplies-DataBase\terraform
  cp terraform.tfvars.example terraform.tfvars
  ```

- [ ] Preencher `eks_nodes_security_group_id` (ou deixar `""` para liberar o
  CIDR da VPC).

- [ ] Gerar a senha **exclusiva deste banco** (não reutilize de outro repo):

  ```powershell
  $bytes = New-Object byte[] 24
  [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
  $password = [Convert]::ToBase64String($bytes)
  New-Item -ItemType Directory -Force .secrets | Out-Null
  Set-Content -Path .secrets\db_password.txt -Value $password -NoNewline
  ```

- [ ] Guardar essa senha em um gerenciador de senhas (ela será necessária no
  GitHub e no deploy do serviço).

- [ ] Criar o tfvars do bootstrap:

  ```powershell
  cd bootstrap
  cp terraform.tfvars.example terraform.tfvars
  ```

  Deixe `github_oidc_subject` comentado por enquanto.

---

## 4. Descobrir o OIDC subject do repositório

- [ ] Garantir que o código está na `main` (após o merge do PR).
- [ ] GitHub → **Actions** → **Terraform - Mekano Supplies Database** →
  **Run workflow** → action `plan`.
- [ ] O run vai falhar (role ainda não existe). Abrir o log do passo
  **"Debug OIDC claims"** e copiar o campo `sub`:

  ```text
  repo:<owner_id>@<owner>/<repo_id>@<repo>:ref:refs/heads/main
  ```

- [ ] Colar no `terraform/bootstrap/terraform.tfvars`:

  ```hcl
  github_oidc_subject = "repo:<owner_id>@<owner>/<repo_id>@<repo>:ref:refs/heads/main"
  ```

---

## 5. Rodar o bootstrap (S3 + DynamoDB + role OIDC)

- [ ] Executar:

  ```powershell
  cd C:\Users\giova\projetos\FIAP\Mekano-Supplies-DataBase\terraform\bootstrap
  terraform init
  terraform apply
  ```

- [ ] Copiar o output `terraform_role_arn`:

  ```text
  arn:aws:iam::<ACCOUNT_ID>:role/MekanoSuppliesDatabaseTerraformRole
  ```

- [ ] Conferir no console **IAM → Roles** que a role existe e que a trust
  policy contém o `sub` correto.

> O state do bootstrap é local (`terraform/bootstrap/terraform.tfstate`) e não
> é commitado. Guarde-o: ele é o que permite atualizar a role depois.

---

## 6. Cadastrar os secrets no GitHub Actions

GitHub → repositório → **Settings → Secrets and variables → Actions →
Repository secrets → New repository secret**.

- [ ] `AWS_TERRAFORM_ROLE_TO_ASSUME` = ARN do passo 5.
- [ ] `TF_VAR_DB_PASSWORD` = conteúdo de `terraform/.secrets/db_password.txt`
  (senha exclusiva deste banco).

Regras:

- [ ] **Não** cadastrar access keys da AWS.
- [ ] **Não** reutilizar a senha de outro repositório `*-DataBase`.
- [ ] Não é necessário `EXPECTED_ACCOUNT_ID`: o workflow deriva conta e role do
  próprio ARN.

---

## 7. Executar plan/apply

- [ ] GitHub → **Actions → Terraform - Mekano Supplies Database → Run
  workflow** → `plan`.
- [ ] Revisar o plano: criação de SG, DB subnet group, parameter group e RDS.
- [ ] Rodar `apply`.
- [ ] Confirmar que o workflow publicou o endpoint:
  `/mekano/supplies/db/endpoint`.

Verificação local opcional:

```powershell
aws ssm get-parameter --name /mekano/supplies/db/endpoint --query Parameter.Value --output text
```

- [ ] No console **RDS**, confirmar a instância `mekano-supplies-dev` como
  `Available` e `Publicly accessible: No`.

---

## 8. Configurar o consumo pelo microsserviço

- [ ] Obter os valores:

  ```powershell
  cd C:\Users\giova\projetos\FIAP\Mekano-Supplies-DataBase\terraform
  terraform output -raw db_endpoint
  terraform output -raw jdbc_url
  terraform output -raw db_username
  ```

- [ ] Atualizar o deploy do Supplies (fora deste repositório):

  ```text
  SUPPLIES_DB_HOST=<endpoint>
  SUPPLIES_DB_PORT=5432
  SUPPLIES_DB_NAME=mekano_supplies
  SUPPLIES_DB_USER=mekano_supplies
  SUPPLIES_DB_PASSWORD=<senha-exclusiva-do-Supplies>
  ```

- [ ] Criar/atualizar o Secret do Kubernetes com a senha (nunca no código).
- [ ] Validar o healthcheck do serviço após o deploy.

---

## 9. Checklist de isolamento (antes de considerar concluído)

- [ ] O RDS do Supplies tem `db_name`, usuário e senha **diferentes** dos
  demais bancos.
- [ ] O state deste repositório está em bucket/tabela próprios
  (`mekano-supplies-tfstate` / `mekano-supplies-tflock`).
- [ ] `terraform destroy` deste repositório não lista recursos de outros bancos,
  da VPC ou do EKS.
- [ ] O secret `TF_VAR_DB_PASSWORD` deste repositório difere do secret do
  Supplies.
- [ ] Nenhum arquivo `terraform.tfvars`, `.tfstate` ou `.secrets/` foi commitado.

---

## 10. Troca futura de conta AWS

- [ ] Confirmar o provider OIDC do GitHub na nova conta.
- [ ] Rodar o bootstrap na nova conta (bucket + lock + role).
- [ ] Se o bucket `mekano-supplies-tfstate` já existir globalmente, escolher
  outro nome e atualizar `terraform/backend.hcl`.
- [ ] Atualizar `AWS_TERRAFORM_ROLE_TO_ASSUME` no GitHub com o novo ARN.
- [ ] Rotacionar `TF_VAR_db_password` (recomendado) e atualizar o Secret do
  Kubernetes.
- [ ] Rodar `plan`/`apply` e atualizar o endpoint no deploy.
- [ ] Confirmar a existência da VPC compartilhada na nova conta **antes** do
  apply.

---

## 11. Destruir o ambiente (se necessário)

- [ ] Actions → `destroy` → digitar `destroy` na confirmação.
- [ ] Ou localmente:

  ```powershell
  cd terraform
  $env:TF_VAR_db_password = Get-Content .secrets\db_password.txt -Raw
  terraform destroy
  ```

- [ ] Lembrar: o bootstrap (bucket, lock e role) **não** é destruído.
- [ ] Se quiser remover o SSM: o workflow já apaga
  `/mekano/supplies/db/endpoint` após o destroy.
