# Copie para terraform.tfvars (gitignored) e ajuste. A senha NUNCA va aqui:
# defina via TF_VAR_db_password (PowerShell: $env:TF_VAR_db_password="...").
# IMPORTANTE: use uma senha exclusiva deste banco. Nunca reutilize a senha de
# outro microsservico.
aws_region  = "us-east-1"
environment = "dev"

db_name                    = "mekano_supplies"
db_username                = "mekano_supplies"
db_instance_class          = "db.t4g.micro"
db_allocated_storage       = 20
db_max_allocated_storage   = 100
db_multi_az                = false
db_apply_immediately       = true
db_backup_retention_period = 0

# SG dos worker nodes do EKS (terraform output -raw node_security_group_id
# no Mekano-Infrastructure-K8s). Vazio = libera 5432 para o CIDR da VPC.
eks_nodes_security_group_id = ""

# Acesso direto a porta 5432 (VPN/IP fixo). Vazio = nenhum acesso direto.
db_allowed_cidrs = []
