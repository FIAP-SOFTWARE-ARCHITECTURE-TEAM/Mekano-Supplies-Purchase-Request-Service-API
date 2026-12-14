variable "aws_region" {
  description = "Região AWS onde o backend remoto será criado."
  type        = string
  default     = "us-east-1"
}

variable "state_bucket_name" {
  description = "Nome globalmente único do bucket S3 para o state do Terraform deste repositório."
  type        = string
}

variable "lock_table_name" {
  description = "Nome da tabela DynamoDB usada para lock do state."
  type        = string
  default     = "mekano-supplies-tflock"
}

variable "github_oidc_subject" {
  description = "Claim 'sub' aceita pela trust policy do role de Terraform. O GitHub emite o formato repo:<owner_id>@<owner>/<repo_id>@<repo>:ref:<ref> (IDs como proteção anti-replay). Descubra o valor real no log do passo 'Debug OIDC claims' do terraform.yml. OBRIGATÓRIO: não há default seguro."
  type        = string

  validation {
    condition     = can(regex("^repo:[^<> ]+$", var.github_oidc_subject))
    error_message = "github_oidc_subject deve ser o valor real da claim 'sub' (formato repo:<owner_id>@<owner>/<repo_id>@<repo>:ref:<ref>), sem placeholders."
  }
}

variable "terraform_role_name" {
  description = "Nome do role IAM assumido pelo GitHub Actions via OIDC para rodar o Terraform."
  type        = string
  default     = "MekanoSuppliesDatabaseTerraformRole"
}

variable "terraform_role_policy_arns" {
  description = "Policies anexadas ao role de Terraform. Default amplo; troque por uma policy escopada se preferir."
  type        = list(string)
  default     = ["arn:aws:iam::aws:policy/AdministratorAccess"]
}

variable "tags" {
  description = "Tags padrão aplicadas aos recursos do backend."
  type        = map(string)
  default = {
    Project   = "mekano-supplies-database"
    Service   = "supplies"
    ManagedBy = "terraform"
    Component = "terraform-backend"
  }
}
