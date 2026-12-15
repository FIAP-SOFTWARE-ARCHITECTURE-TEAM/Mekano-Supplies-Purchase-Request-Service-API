# VPC compartilhada criada pelo mekano-shared-infra (stack 10-network).
# O banco do Supplies não cria VPC nem subnets próprias.
data "aws_vpc" "shared" {
  filter {
    name   = "tag:Name"
    values = [var.vpc_name]
  }

  filter {
    name   = "state"
    values = ["available"]
  }
}

# Subnets privadas da VPC compartilhada (usadas também pelo EKS).
data "aws_subnets" "private" {
  filter {
    name   = "vpc-id"
    values = [data.aws_vpc.shared.id]
  }

  tags = var.private_subnet_tags
}
