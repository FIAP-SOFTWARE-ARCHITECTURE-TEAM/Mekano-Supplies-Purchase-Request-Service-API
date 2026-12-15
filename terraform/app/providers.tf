terraform {
  required_version = ">= 1.10.0"

  # Reservado para a infraestrutura da aplicação (IRSA/deploy) na próxima etapa.
  # Quando os recursos forem adicionados, configure o backend S3 compartilhado.
  backend "s3" {}

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.0"
    }
  }
}

provider "aws" {
  region = "us-east-1"
}
