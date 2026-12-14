
resource "aws_security_group" "rds" {
  name        = "${local.name_prefix}-${var.environment}-rds-sg"
  description = "Security Group do RDS PostgreSQL exclusivo do microsservico Supplies."
  vpc_id      = data.aws_vpc.mekano.id

  tags = {
    Name = "${local.name_prefix}-${var.environment}-rds-sg"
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
# não for informado. Mantém o comportamento do Mekano-Infrastructure-Database.
resource "aws_vpc_security_group_ingress_rule" "rds_from_shared_vpc" {
  count = var.eks_nodes_security_group_id == "" ? 1 : 0

  security_group_id = aws_security_group.rds.id
  description       = "PostgreSQL da VPC compartilhada Mekano"
  cidr_ipv4         = data.aws_vpc.mekano.cidr_block
  from_port         = 5432
  to_port           = 5432
  ip_protocol       = "tcp"
}

# Acesso adicional explícito, quando necessário.
resource "aws_vpc_security_group_ingress_rule" "rds_from_allowed_cidrs" {
  for_each = toset(var.db_allowed_cidrs)

  security_group_id = aws_security_group.rds.id
  description       = "PostgreSQL de cliente autorizado"
  cidr_ipv4         = each.value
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
