variable "use_localstack" {
  description = "true para crear los recursos en LocalStack; false para hacerlo en AWS (por ejemplo, AWS Academy)."
  type        = bool
  default     = false
}

variable "localstack_endpoint" {
  description = "URL de LocalStack. Solo se usa cuando use_localstack es true."
  type        = string
  default     = "http://localhost:4566"
}

variable "aws_region" {
  description = "Región de AWS. AWS Academy suele limitarla a us-east-1 o us-west-2."
  type        = string
  default     = "us-east-1"
}

variable "name_prefix" {
  description = "Prefijo de los nombres del topic, las colas y el bucket."
  type        = string
  default     = "urbanmove"
}

variable "consumers" {
  description = "Servicios y lambdas que consumen eventos. Cada uno tiene su cola y su dead-letter queue (ver docs/events.md)."
  type        = set(string)
  default = [
    "availability",
    "history",
    "identity",
    "reservations",
    "datalake-ingest",
    "maintenance-orders",
    "relocation-orders",
    "maintenance-detection",
  ]
}

variable "max_receive_count" {
  description = "Intentos fallidos antes de que un mensaje pase a la dead-letter queue."
  type        = number
  default     = 3
}

variable "deploy_expiration_lambda" {
  description = "true para crear la Lambda de expiración de reservas y su programación. Necesita el jar compilado y jwt_secret."
  type        = bool
  default     = false
}

variable "expiration_lambda_jar" {
  description = "Ruta del jar de la Lambda. Si es null se usa lambdas/expiration/target/expiration-lambda.jar."
  type        = string
  default     = null
}

variable "lambda_role_name" {
  description = "Rol de IAM que usan las Lambdas en AWS. En AWS Academy no se pueden crear roles y se usa LabRole."
  type        = string
  default     = "LabRole"
}

variable "reservations_url" {
  description = "URL desde la que la Lambda llama a reservations. El valor por defecto es el nombre del servicio en la red de Docker Compose."
  type        = string
  default     = "http://reservations:8084"
}

variable "jwt_secret" {
  description = "Secreto con el que la Lambda firma su token de servicio: el mismo que JWT_SECRET. Pásalo con -var o TF_VAR_jwt_secret; nunca en un fichero del repositorio."
  type        = string
  default     = null
  sensitive   = true
}

variable "deploy_ingest_lambda" {
  description = "true para crear la Lambda que copia los eventos de la cola datalake-ingest a la capa raw del Data Lake. Necesita el jar compilado."
  type        = bool
  default     = false
}

variable "ingest_lambda_jar" {
  description = "Ruta del jar de la Lambda de ingesta. Si es null se usa lambdas/ingestion/target/ingestion-lambda.jar."
  type        = string
  default     = null
}

variable "deploy_detection_lambda" {
  description = "true para crear la Lambda que detecta batería baja en los RideFinished y publica VehicleBatteryLow (ADR-011). Necesita el jar compilado."
  type        = bool
  default     = false
}

variable "detection_lambda_jar" {
  description = "Ruta del jar de la Lambda de detección. Si es null se usa lambdas/detection/target/detection-lambda.jar."
  type        = string
  default     = null
}

variable "low_battery_threshold" {
  description = "Porcentaje de batería por debajo del cual la Lambda de detección abre una orden de mantenimiento. Debe coincidir con LOW_BATTERY_THRESHOLD de availability."
  type        = number
  default     = 20

  validation {
    condition     = var.low_battery_threshold >= 0 && var.low_battery_threshold <= 100
    error_message = "low_battery_threshold debe estar entre 0 y 100."
  }
}

variable "lambda_aws_endpoint" {
  description = "Endpoint de AWS al que llaman las Lambdas. En LocalStack es http://localstack:4566 (el nombre del contenedor en la red de Compose); en AWS se deja en null y usan el S3 real."
  type        = string
  default     = null
}

variable "deploy_refinement_lambda" {
  description = "true para crear la Lambda que refina el Data Lake (raw a trusted y curated, ADR-013) y su programación cada minuto. Necesita el jar compilado."
  type        = bool
  default     = false
}

variable "refinement_lambda_jar" {
  description = "Ruta del jar de la Lambda de refinado. Si es null se usa lambdas/refinement/target/refinement-lambda.jar."
  type        = string
  default     = null
}

variable "refinement_lookback_days" {
  description = "Días hacia atrás (contando hoy) que reconstruye cada ejecución de la Lambda de refinado."
  type        = number
  default     = 2

  validation {
    condition     = var.refinement_lookback_days >= 1 && var.refinement_lookback_days <= 14 && floor(var.refinement_lookback_days) == var.refinement_lookback_days
    error_message = "refinement_lookback_days debe ser un entero entre 1 y 14."
  }
}

variable "deploy_marts_lambda" {
  description = "true para crear la Lambda que construye los data marts de Analytics a partir de curated (ADR-013) y su programación cada minuto. Necesita el jar compilado, jwt_secret y la Lambda de refinado funcionando."
  type        = bool
  default     = false
}

variable "marts_lambda_jar" {
  description = "Ruta del jar de la Lambda de marts. Si es null se usa lambdas/marts/target/marts-lambda.jar."
  type        = string
  default     = null
}

variable "marts_lookback_days" {
  description = "Días hacia atrás (contando hoy) que reconstruye cada ejecución de la Lambda de marts."
  type        = number
  default     = 2

  validation {
    condition     = var.marts_lookback_days >= 1 && var.marts_lookback_days <= 14 && floor(var.marts_lookback_days) == var.marts_lookback_days
    error_message = "marts_lookback_days debe ser un entero entre 1 y 14."
  }
}

variable "analytics_url" {
  description = "URL desde la que las Lambdas llaman a analytics. El valor por defecto es el nombre del servicio en la red de Docker Compose. Lo usan la Lambda de marts y la de recolocación."
  type        = string
  default     = "http://analytics:8090"
}
