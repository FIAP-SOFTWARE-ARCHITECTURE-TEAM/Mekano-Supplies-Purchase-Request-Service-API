variable "aws_region" {
  description = "Região AWS onde a infraestrutura do banco será criada."
  type        = string
  default     = "us-east-1"
}

variable "environment" {
  description = "Ambiente. Usado em nomes e tags; 'prod' ativa deletion protection e snapshot final."
  type        = string
  default     = "dev"

  validation {
    condition     = contains(["dev", "staging", "prod"], var.environment)
    error_message = "environment deve ser dev, staging ou prod."
  }
}

# --- Rede compartilhada -----------------------------------------------------

variable "private_subnet_tags" {
  description = "Tags usadas para descobrir as subnets privadas da VPC compartilhada (criadas pelo Mekano-Infrastructure-K8s). O RDS usa essas subnets; não são criadas subnets próprias."
  type        = map(string)
  default = {
    "kubernetes.io/role/internal-elb" = "1"
  }
}

variable "eks_nodes_security_group_id" {
  description = "ID opcional do Security Group dos worker nodes do EKS (output node_security_group_id do Mekano-Infrastructure-K8s). Quando vazio, a porta 5432 é liberada para o CIDR da VPC compartilhada."
  type        = string
  default     = ""
}

# --- Banco de dados (RDS PostgreSQL) -----------------------------------------

variable "db_name" {
  description = "Nome do database inicial criado no RDS."
  type        = string
  default     = "mekano_supplies"
}

variable "db_username" {
  description = "Usuário master do RDS, exclusivo deste microsserviço."
  type        = string
  default     = "mekano_supplies"
}

variable "db_password" {
  description = "Senha do usuário master do RDS, exclusiva deste banco. Prefira TF_VAR_db_password; nunca commitar e nunca reutilizar em outro serviço."
  type        = string
  sensitive   = true

  validation {
    condition     = var.db_password == null ? true : length(var.db_password) >= 12
    error_message = "A senha do banco deve ter pelo menos 12 caracteres."
  }
}

variable "db_instance_class" {
  description = "Classe da instância RDS."
  type        = string
  default     = "db.t4g.micro"
}

variable "db_allocated_storage" {
  description = "Armazenamento alocado (GiB)."
  type        = number
  default     = 20
}

variable "db_max_allocated_storage" {
  description = "Teto do autoscaling de armazenamento (GiB)."
  type        = number
  default     = 100
}

variable "db_multi_az" {
  description = "Habilita Multi-AZ na instância RDS."
  type        = bool
  default     = false
}

variable "db_apply_immediately" {
  description = "Aplica modificações do RDS imediatamente."
  type        = bool
  default     = true
}

variable "db_backup_retention_period" {
  description = "Dias de retenção de backup automático (0-7). ATENÇÃO: contas AWS em free tier só permitem 0. Use 7 em contas pagas/prod."
  type        = number
  default     = 0

  validation {
    condition     = var.db_backup_retention_period >= 0 && var.db_backup_retention_period <= 7
    error_message = "db_backup_retention_period deve estar entre 0 e 7."
  }
}

# --- Acesso ao banco ----------------------------------------------------------

variable "db_allowed_cidrs" {
  description = "CIDRs/IPv4 autorizados a acessar a porta 5432 (ex.: IP fixo da dev machine via VPN). Deixe vazio para nenhum acesso direto."
  type        = list(string)
  default     = []
}
