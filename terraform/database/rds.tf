locals {
  name_prefix = "${var.service_name}-${var.environment}"
}

resource "aws_db_subnet_group" "database" {
  name        = "${local.name_prefix}-db-subnet-group"
  description = "Subnets privadas da VPC compartilhada Mekano para o RDS do Supplies (${var.environment})"
  subnet_ids  = data.aws_subnets.private.ids

  tags = {
    Name = "${local.name_prefix}-db-subnet-group"
  }
}

resource "aws_security_group" "rds" {
  name        = "${local.name_prefix}-rds-sg"
  description = "Security Group do RDS PostgreSQL exclusivo do microsservico Supplies."
  vpc_id      = data.aws_vpc.shared.id

  tags = {
    Name = "${local.name_prefix}-rds-sg"
  }
}

# Preferencial: acesso apenas a partir do Security Group dos worker nodes do EKS.
resource "aws_vpc_security_group_ingress_rule" "rds_from_eks_nodes" {
  count = var.eks_nodes_security_group_id == "" ? 0 : 1

  security_group_id            = aws_security_group.rds.id
  description                  = "PostgreSQL a partir dos nodes do EKS"
  referenced_security_group_id = var.eks_nodes_security_group_id
  from_port                    = 5432
  to_port                      = 5432
  ip_protocol                  = "tcp"
}

# Fallback: libera 5432 para o CIDR da VPC compartilhada quando o SG do EKS
# não for informado.
resource "aws_vpc_security_group_ingress_rule" "rds_from_shared_vpc" {
  count = var.eks_nodes_security_group_id == "" ? 1 : 0

  security_group_id = aws_security_group.rds.id
  description       = "PostgreSQL da VPC compartilhada Mekano"
  cidr_ipv4         = data.aws_vpc.shared.cidr_block
  from_port         = 5432
  to_port           = 5432
  ip_protocol       = "tcp"
}

resource "aws_vpc_security_group_egress_rule" "rds_all" {
  security_group_id = aws_security_group.rds.id
  description       = "Saida total (default do SG)"
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "-1"
}

resource "random_password" "db" {
  length           = 24
  special          = true
  override_special = "!#$%&*()-_=+[]{}<>:?"
}

resource "aws_db_instance" "database" {
  identifier     = "${local.name_prefix}-db"
  engine         = "postgres"
  engine_version = "16"
  instance_class = var.db_instance_class

  allocated_storage     = var.db_allocated_storage
  max_allocated_storage = var.db_max_allocated_storage
  storage_type          = "gp3"
  storage_encrypted     = true

  db_name  = var.db_name
  username = var.db_username
  password = random_password.db.result
  port     = 5432

  db_subnet_group_name   = aws_db_subnet_group.database.name
  vpc_security_group_ids = [aws_security_group.rds.id]
  publicly_accessible    = false
  multi_az               = var.db_multi_az

  auto_minor_version_upgrade = true
  apply_immediately          = true

  backup_retention_period   = var.db_backup_retention_period
  deletion_protection       = var.db_deletion_protection
  skip_final_snapshot       = var.db_skip_final_snapshot
  final_snapshot_identifier = var.db_skip_final_snapshot ? null : "${local.name_prefix}-final-snapshot"

  tags = {
    Name = "${local.name_prefix}-db"
  }
}

resource "aws_secretsmanager_secret" "db" {
  name                    = "${var.project_name}/${var.environment}/${var.service_name}/db"
  description             = "Credenciais do RDS PostgreSQL do ${var.service_name}"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "db" {
  secret_id = aws_secretsmanager_secret.db.id
  secret_string = jsonencode({
    username = aws_db_instance.database.username
    password = random_password.db.result
    dbname   = aws_db_instance.database.db_name
    host     = aws_db_instance.database.address
    port     = aws_db_instance.database.port
    jdbc_url = "jdbc:postgresql://${aws_db_instance.database.address}:${aws_db_instance.database.port}/${aws_db_instance.database.db_name}"
  })
}
