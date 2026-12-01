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

variable "deploy_relocation_lambda" {
  description = "true para crear la Lambda que detecta zonas con déficit y publica DemandHotspotDetected (ADR-012) y su programación cada 5 minutos. Necesita el jar compilado, jwt_secret, analytics con el mart de demanda al día y availability."
  type        = bool
  default     = false
}

variable "relocation_lambda_jar" {
  description = "Ruta del jar de la Lambda de recolocación. Si es null se usa lambdas/relocation/target/relocation-lambda.jar."
  type        = string
  default     = null
}

variable "availability_url" {
  description = "URL desde la que la Lambda de recolocación llama a availability. El valor por defecto es el nombre del servicio en la red de Docker Compose."
  type        = string
  default     = "http://availability:8083"
}

# La regla de la sección 8.3 del enunciado: "más de 10 peticiones en la última hora y menos de 3 disponibles".
variable "relocation_requests_above" {
  description = "Una zona es hotspot si sus peticiones de un tipo en la última hora superan este número."
  type        = number
  default     = 10

  validation {
    condition     = var.relocation_requests_above >= 0 && floor(var.relocation_requests_above) == var.relocation_requests_above
    error_message = "relocation_requests_above debe ser un entero mayor o igual que 0."
  }
}

variable "relocation_available_below" {
  description = "Una zona es hotspot si sus vehículos disponibles de ese tipo están por debajo de este número."
  type        = number
  default     = 3

  validation {
    condition     = var.relocation_available_below >= 1 && floor(var.relocation_available_below) == var.relocation_available_below
    error_message = "relocation_available_below debe ser un entero mayor o igual que 1."
  }
}

variable "relocation_max_data_age_minutes" {
  description = "Si el dataUpTo del mart de demanda es más antiguo que esto, la Lambda de recolocación no decide: el mart está parado (ADR-012)."
  type        = number
  default     = 30

  # Por debajo de 5 fallaría aunque todo funcione: refinado y marts se ejecutan cada minuto y tardan en encadenarse.
  validation {
    condition     = var.relocation_max_data_age_minutes >= 5 && floor(var.relocation_max_data_age_minutes) == var.relocation_max_data_age_minutes
    error_message = "relocation_max_data_age_minutes debe ser un entero mayor o igual que 5."
  }
}
