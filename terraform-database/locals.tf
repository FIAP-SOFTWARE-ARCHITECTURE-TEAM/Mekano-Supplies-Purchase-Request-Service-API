locals {
  name_prefix = "mekano-supplies"

  common_tags = {
    Project     = "mekano-supplies-database"
    Service     = "supplies"
    Environment = var.environment
    ManagedBy   = "terraform"
  }
}
