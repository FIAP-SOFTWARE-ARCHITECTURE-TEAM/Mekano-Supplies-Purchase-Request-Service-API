# Amazon RDS PostgreSQL 16 exclusivo do microsserviço Supplies.
# Segue o padrão flat (um .tf por recurso) do Mekano-Infrastructure-Database,
# sem módulos externos. A rede é compartilhada: o DB subnet group usa as
# subnets privadas do EKS na VPC do Mekano-Infrastructure-K8s.
resource "aws_db_subnet_group" "database" {
  name        = "${local.name_prefix}-${var.environment}-db-subnet-group"
  description = "Subnets privadas da VPC compartilhada Mekano para o RDS do Supplies"
  subnet_ids  = data.aws_subnets.private.ids

  tags = {
    Name = "${local.name_prefix}-${var.environment}-db-subnet-group"
  }
}

resource "aws_db_parameter_group" "database" {
  name   = "${local.name_prefix}-${var.environment}-pg16"
  family = "postgres16"

  tags = {
    Name = "${local.name_prefix}-${var.environment}-pg16"
  }
}

resource "aws_db_instance" "database" {
  identifier     = "${local.name_prefix}-${var.environment}"
  engine         = "postgres"
  engine_version = "16"

  instance_class        = var.db_instance_class
  allocated_storage     = var.db_allocated_storage
  max_allocated_storage = var.db_max_allocated_storage
  storage_type          = "gp3"
  storage_encrypted     = true

  db_name  = var.db_name
  username = var.db_username
  password = var.db_password
  port     = 5432

  db_subnet_group_name   = aws_db_subnet_group.database.name
  parameter_group_name   = aws_db_parameter_group.database.name
  vpc_security_group_ids = [aws_security_group.rds.id]
  publicly_accessible    = false

  backup_retention_period = var.db_backup_retention_period
  backup_window           = "01:00-02:00"
  maintenance_window      = "mon:03:00-mon:04:00"

  auto_minor_version_upgrade = true
  apply_immediately          = var.db_apply_immediately
  multi_az                   = var.db_multi_az

  enabled_cloudwatch_logs_exports = ["postgresql", "upgrade"]
  copy_tags_to_snapshot           = true

  skip_final_snapshot       = var.environment != "prod"
  final_snapshot_identifier = "${local.name_prefix}-${var.environment}-final-snapshot"
  deletion_protection       = var.environment == "prod"
}
