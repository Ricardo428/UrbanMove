############################
# Lambda de expiración de reservas
############################

# Solo se crean con deploy_expiration_lambda / deploy_ingest_lambda / deploy_detection_lambda / deploy_refinement_lambda / deploy_marts_lambda = true: necesitan
# el jar ya compilado (./mvnw package -pl lambdas/<nombre> -am) y, la de expiración, el secreto JWT.
locals {
  deploy_expiration = var.deploy_expiration_lambda ? 1 : 0
  deploy_ingest     = var.deploy_ingest_lambda ? 1 : 0
  deploy_detection  = var.deploy_detection_lambda ? 1 : 0
  deploy_refinement = var.deploy_refinement_lambda ? 1 : 0
  deploy_marts      = var.deploy_marts_lambda ? 1 : 0

  expiration_jar = coalesce(
    var.expiration_lambda_jar,
    "${path.module}/../../lambdas/expiration/target/expiration-lambda.jar",
  )

  ingest_jar = coalesce(
    var.ingest_lambda_jar,
    "${path.module}/../../lambdas/ingestion/target/ingestion-lambda.jar",
  )

  detection_jar = coalesce(
    var.detection_lambda_jar,
    "${path.module}/../../lambdas/detection/target/detection-lambda.jar",
  )

  refinement_jar = coalesce(
    var.refinement_lambda_jar,
    "${path.module}/../../lambdas/refinement/target/refinement-lambda.jar",
  )

  marts_jar = coalesce(
    var.marts_lambda_jar,
    "${path.module}/../../lambdas/marts/target/marts-lambda.jar",
  )
}

# En AWS Academy no se pueden crear roles: se usa el del laboratorio (LabRole).
# LocalStack no comprueba el rol, así que le basta un ARN con el formato correcto.
data "aws_iam_role" "lab" {
  count = (var.deploy_expiration_lambda || var.deploy_ingest_lambda || var.deploy_detection_lambda || var.deploy_refinement_lambda || var.deploy_marts_lambda) && !var.use_localstack ? 1 : 0
  name  = var.lambda_role_name
}

locals {
  lambda_role_arn = var.use_localstack ? "arn:aws:iam::000000000000:role/lambda-role" : try(data.aws_iam_role.lab[0].arn, null)
}

resource "aws_lambda_function" "expiration" {
  count = local.deploy_expiration

  function_name    = "${var.name_prefix}-expiration"
  role             = local.lambda_role_arn
  runtime          = "java21"
  handler          = "es.ulpgc.urbanmove.lambdas.expiration.ExpirationHandler::handleRequest"
  filename         = local.expiration_jar
  source_code_hash = filebase64sha256(local.expiration_jar)
  timeout          = 60
  memory_size      = 512

  environment {
    variables = {
      RESERVATIONS_URL     = var.reservations_url
      URBANMOVE_JWT_SECRET = var.jwt_secret
    }
  }

  lifecycle {
    precondition {
      condition     = var.jwt_secret != null && length(var.jwt_secret) >= 32
      error_message = "Define jwt_secret con el mismo valor que JWT_SECRET (al menos 32 caracteres): -var jwt_secret=... o TF_VAR_jwt_secret."
    }
  }
}

# EventBridge dispara la Lambda cada minuto.
resource "aws_cloudwatch_event_rule" "expiration_schedule" {
  count = local.deploy_expiration

  name                = "${var.name_prefix}-expiration-schedule"
  description         = "Ejecuta la Lambda de expiración de reservas cada minuto."
  schedule_expression = "rate(1 minute)"
}

resource "aws_cloudwatch_event_target" "expiration" {
  count = local.deploy_expiration

  rule = aws_cloudwatch_event_rule.expiration_schedule[0].name
  arn  = aws_lambda_function.expiration[0].arn
}

resource "aws_lambda_permission" "allow_eventbridge" {
  count = local.deploy_expiration

  statement_id  = "AllowExecutionFromEventBridge"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.expiration[0].function_name
  principal     = "events.amazonaws.com"
  source_arn    = aws_cloudwatch_event_rule.expiration_schedule[0].arn
}

# EventBridge invoca la Lambda de forma asíncrona y, por defecto, Lambda reintenta dos veces una invocación
# fallida. Aquí sobran: la siguiente ejecución (un minuto después) vuelve a encontrar las reservas que
# fallaron, y los reintentos solo repetirían las mismas llamadas y el mismo error en los logs.
resource "aws_lambda_function_event_invoke_config" "expiration" {
  count = local.deploy_expiration

  function_name          = aws_lambda_function.expiration[0].function_name
  maximum_retry_attempts = 0
}

############################
# Lambda de ingesta al Data Lake (ADR-010)
############################

# Copia cada evento de la cola datalake-ingest a la capa raw de S3.
resource "aws_lambda_function" "ingest" {
  count = local.deploy_ingest

  function_name    = "${var.name_prefix}-datalake-ingest"
  role             = local.lambda_role_arn
  runtime          = "java21"
  handler          = "es.ulpgc.urbanmove.lambdas.ingestion.IngestHandler::handleRequest"
  filename         = local.ingest_jar
  source_code_hash = filebase64sha256(local.ingest_jar)
  timeout          = 30
  memory_size      = 512

  environment {
    # DATALAKE_ENDPOINT solo existe en local: en AWS la Lambda usa el S3 de verdad.
    variables = merge(
      { DATALAKE_BUCKET = aws_s3_bucket.data_lake.bucket },
      var.lambda_aws_endpoint == null ? {} : { DATALAKE_ENDPOINT = var.lambda_aws_endpoint },
    )
  }
}

# Lambda lee la cola por su cuenta y le entrega los mensajes en lotes. ReportBatchItemFailures permite que la
# función diga qué mensajes del lote fallaron: SQS borra los demás y solo reentrega esos, que tras
# max_receive_count intentos acaban en la dead-letter queue.
resource "aws_lambda_event_source_mapping" "ingest" {
  count = local.deploy_ingest

  event_source_arn                   = aws_sqs_queue.queue["datalake-ingest"].arn
  function_name                      = aws_lambda_function.ingest[0].arn
  batch_size                         = 10
  maximum_batching_window_in_seconds = 5
  function_response_types            = ["ReportBatchItemFailures"]

  lifecycle {
    precondition {
      condition     = contains(var.consumers, "datalake-ingest")
      error_message = "consumers debe incluir datalake-ingest: es la cola que lee la Lambda de ingesta."
    }
  }
}

############################
# Lambda de detección de mantenimiento (ADR-011)
############################

# Lee los RideFinished de la cola maintenance-detection y, si la batería quedó por debajo del umbral,
# publica VehicleBatteryLow en el bus. maintenance-orders lo consume y abre la orden.
resource "aws_lambda_function" "detection" {
  count = local.deploy_detection

  function_name    = "${var.name_prefix}-maintenance-detection"
  role             = local.lambda_role_arn
  runtime          = "java21"
  handler          = "es.ulpgc.urbanmove.lambdas.detection.DetectionHandler::handleRequest"
  filename         = local.detection_jar
  source_code_hash = filebase64sha256(local.detection_jar)
  timeout          = 30
  memory_size      = 512

  environment {
    # SNS_ENDPOINT solo existe en local: en AWS la Lambda usa el SNS de verdad.
    variables = merge(
      {
        TOPIC_ARN             = aws_sns_topic.event_bus.arn
        LOW_BATTERY_THRESHOLD = tostring(var.low_battery_threshold)
      },
      var.lambda_aws_endpoint == null ? {} : { SNS_ENDPOINT = var.lambda_aws_endpoint },
    )
  }
}

# Igual que la de ingesta: lotes de 10 y ReportBatchItemFailures, para que solo se reentreguen (y acaben, tras
# max_receive_count intentos, en la dead-letter queue) los mensajes que fallaron.
resource "aws_lambda_event_source_mapping" "detection" {
  count = local.deploy_detection

  event_source_arn                   = aws_sqs_queue.queue["maintenance-detection"].arn
  function_name                      = aws_lambda_function.detection[0].arn
  batch_size                         = 10
  maximum_batching_window_in_seconds = 5
  function_response_types            = ["ReportBatchItemFailures"]

  lifecycle {
    precondition {
      condition     = contains(var.consumers, "maintenance-detection")
      error_message = "consumers debe incluir maintenance-detection: es la cola que lee la Lambda de detección."
    }
  }
}

############################
# Lambda de refinado del Data Lake (ADR-013)
############################

# Reconstruye las capas trusted y curated a partir de raw. Es idempotente, así que basta con ejecutarla cada
# minuto sobre los últimos días; también se puede invocar a mano para recalcular un periodo:
#   aws lambda invoke --function-name <prefijo>-datalake-refinement --payload '{"fromDate":"2026-11-20"}' out.json
resource "aws_lambda_function" "refinement" {
  count = local.deploy_refinement

  function_name    = "${var.name_prefix}-datalake-refinement"
  role             = local.lambda_role_arn
  runtime          = "java21"
  handler          = "es.ulpgc.urbanmove.lambdas.refinement.RefinementHandler::handleRequest"
  filename         = local.refinement_jar
  source_code_hash = filebase64sha256(local.refinement_jar)
  # Lee y reescribe los ficheros de varios días: más tiempo y memoria que las Lambdas de un solo evento.
  timeout     = 120
  memory_size = 1024

  environment {
    variables = merge(
      {
        DATALAKE_BUCKET          = aws_s3_bucket.data_lake.bucket
        REFINEMENT_LOOKBACK_DAYS = tostring(var.refinement_lookback_days)
      },
      var.lambda_aws_endpoint == null ? {} : { DATALAKE_ENDPOINT = var.lambda_aws_endpoint },
    )
  }
}

resource "aws_cloudwatch_event_rule" "refinement_schedule" {
  count = local.deploy_refinement

  name                = "${var.name_prefix}-refinement-schedule"
  description         = "Ejecuta la Lambda de refinado del Data Lake cada minuto."
  schedule_expression = "rate(1 minute)"
}

resource "aws_cloudwatch_event_target" "refinement" {
  count = local.deploy_refinement

  rule = aws_cloudwatch_event_rule.refinement_schedule[0].name
  arn  = aws_lambda_function.refinement[0].arn
}

resource "aws_lambda_permission" "allow_eventbridge_refinement" {
  count = local.deploy_refinement

  statement_id  = "AllowExecutionFromEventBridge"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.refinement[0].function_name
  principal     = "events.amazonaws.com"
  source_arn    = aws_cloudwatch_event_rule.refinement_schedule[0].arn
}

# Sin reintentos: la ejecución del minuto siguiente reconstruye lo mismo, y repetir solo duplicaría el error.
resource "aws_lambda_function_event_invoke_config" "refinement" {
  count = local.deploy_refinement

  function_name          = aws_lambda_function.refinement[0].function_name
  maximum_retry_attempts = 0
}

############################
# Lambda de data marts (ADR-013)
############################

# Lee la capa curated y escribe los marts en Analytics con PUT /api/v1/analytics/marts/{mart}. No toca la base de
# datos de Analytics: firma un token de servicio con el secreto JWT (ADR-006), como la Lambda de expiración. El
# dataUpTo de cada ventana es la marca que deja la Lambda de refinado, así que sin ella no escribe nada.
resource "aws_lambda_function" "marts" {
  count = local.deploy_marts

  function_name    = "${var.name_prefix}-datalake-marts"
  role             = local.lambda_role_arn
  runtime          = "java21"
  handler          = "es.ulpgc.urbanmove.lambdas.marts.MartsHandler::handleRequest"
  filename         = local.marts_jar
  source_code_hash = filebase64sha256(local.marts_jar)
  timeout          = 60
  memory_size      = 512

  environment {
    variables = merge(
      {
        DATALAKE_BUCKET      = aws_s3_bucket.data_lake.bucket
        ANALYTICS_URL        = var.analytics_url
        URBANMOVE_JWT_SECRET = var.jwt_secret
        MARTS_LOOKBACK_DAYS  = tostring(var.marts_lookback_days)
      },
      var.lambda_aws_endpoint == null ? {} : { DATALAKE_ENDPOINT = var.lambda_aws_endpoint },
    )
  }

  lifecycle {
    precondition {
      condition     = var.jwt_secret != null && length(var.jwt_secret) >= 32
      error_message = "Define jwt_secret con el mismo valor que JWT_SECRET (al menos 32 caracteres): -var jwt_secret=... o TF_VAR_jwt_secret."
    }
  }
}

resource "aws_cloudwatch_event_rule" "marts_schedule" {
  count = local.deploy_marts

  name                = "${var.name_prefix}-marts-schedule"
  description         = "Ejecuta la Lambda de data marts cada minuto."
  schedule_expression = "rate(1 minute)"
}

resource "aws_cloudwatch_event_target" "marts" {
  count = local.deploy_marts

  rule = aws_cloudwatch_event_rule.marts_schedule[0].name
  arn  = aws_lambda_function.marts[0].arn
}

resource "aws_lambda_permission" "allow_eventbridge_marts" {
  count = local.deploy_marts

  statement_id  = "AllowExecutionFromEventBridge"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.marts[0].function_name
  principal     = "events.amazonaws.com"
  source_arn    = aws_cloudwatch_event_rule.marts_schedule[0].arn
}

# Sin reintentos: la ejecución del minuto siguiente reescribe la misma ventana.
resource "aws_lambda_function_event_invoke_config" "marts" {
  count = local.deploy_marts

  function_name          = aws_lambda_function.marts[0].function_name
  maximum_retry_attempts = 0
}
