
# VPC compartilhada criada pelo Mekano-Infrastructure-K8s.
# O banco do Supplies não cria VPC nem subnets próprias: usa as subnets
# privadas do EKS na VPC compartilhada.
data "aws_vpc" "mekano" {
  filter {
    name   = "tag:Project"
    values = ["mekano"]
  }

  filter {
    name   = "tag:Environment"
    values = [var.environment]
  }

  filter {
    name   = "state"
    values = ["available"]
  }
}

# Subnets privadas do EKS (mesma VPC do cluster e do RDS).
data "aws_subnets" "private" {
  filter {
    name   = "vpc-id"
    values = [data.aws_vpc.mekano.id]
  }

  tags = var.private_subnet_tags
}
