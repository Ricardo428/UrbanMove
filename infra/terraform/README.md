# Infraestructura con Terraform

Define el bus de eventos (un topic SNS y una cola SQS con su dead-letter queue por consumidor) y el bucket S3 del Data Lake (`raw/`, `trusted/` y `curated/`). La misma definición sirve para LocalStack y para AWS.

| Fichero | Contenido |
| :--- | :--- |
| `versions.tf` | Versión mínima de Terraform y del proveedor de AWS. |
| `providers.tf` | Proveedor de AWS. Con `use_localstack = true` apunta a LocalStack. |
| `variables.tf` | Variables y valores por defecto. |
| `main.tf` | Topic, colas, políticas, suscripciones y bucket. |
| `lambdas.tf` | Lambda de expiración de reservas y su programación en EventBridge (solo con `deploy_expiration_lambda = true`), Lambda de ingesta al Data Lake con su conexión a la cola (solo con `deploy_ingest_lambda = true`), Lambda de detección de mantenimiento con su cola (solo con `deploy_detection_lambda = true`), Lambda de refinado del Data Lake (solo con `deploy_refinement_lambda = true`) Lambda de data marts (solo con `deploy_marts_lambda = true`) y Lambda de recolocación (solo con `deploy_relocation_lambda = true`), las tres con su programación en EventBridge. |
| `outputs.tf` | ARN del topic, URLs de colas y nombre del bucket. |
| `localstack.tfvars` | Valores para el uso local. |

## En local (LocalStack)

Con `docker compose up -d` ya en marcha y `localstack` en estado `healthy`:

```
cd infra/terraform
terraform init
terraform apply -var-file=localstack.tfvars
```

Para empezar de cero, `terraform destroy -var-file=localstack.tfvars`. Si has hecho `docker compose down -v`, borra también `terraform.tfstate` de esta carpeta, porque el estado ya no coincidirá con LocalStack.

Para comprobarlo: `terraform output`.

### Lambda de expiración (opcional)

La Lambda caduca las reservas vencidas cada minuto (ver [ADR-007](../../docs/adr-007-lambda-expiracion.md)). No se crea por defecto, porque necesita el jar compilado y el secreto JWT. Desde la raíz del repositorio:

```
./mvnw package -pl lambdas/expiration -am -DskipTests
docker compose --profile apps up -d --build
cd infra/terraform
terraform apply -var-file=localstack.tfvars -var deploy_expiration_lambda=true -var jwt_secret="$JWT_SECRET"
```

En PowerShell, `$env:TF_VAR_jwt_secret = "<el mismo valor que JWT_SECRET del .env>"` y el mismo `terraform apply` sin `-var jwt_secret`. El secreto no se escribe en ningún fichero del repositorio. Para ver que funciona:

```
docker exec urbanmove-localstack awslocal lambda list-functions
docker logs urbanmove-reservations --since 3m | grep lambda-expiration
```

Si reservations no está arrancada, la Lambda falla y lo reintenta al minuto siguiente.

### Lambda de ingesta al Data Lake (opcional)

La Lambda copia cada evento de la cola `urbanmove-datalake-ingest` a la capa `raw/` del bucket (ver [ADR-010](../../docs/adr-010-ingesta-data-lake.md)). No necesita secretos. Desde la raíz del repositorio:

```
./mvnw package -pl lambdas/ingestion -am -DskipTests
cd infra/terraform
terraform apply -var-file=localstack.tfvars -var deploy_ingest_lambda=true
```

Se pueden desplegar las dos Lambdas a la vez con ambas variables. Para comprobarlo, genera algún evento (registra un usuario, por ejemplo) y mira el bucket:

```
docker exec urbanmove-localstack awslocal s3 ls s3://urbanmove-datalake/raw/ --recursive
```

Verás una clave como `raw/event_date=2026-11-14/event_type=UserRegistered/source=identity-service/<eventId>.json`. Los mensajes que la Lambda no puede guardar acaban, tras 3 intentos, en la cola `urbanmove-datalake-ingest-dlq`.

Los eventos que ya estaban en la cola antes de crear la Lambda se procesan al desplegarla.

### Lambda de detección de mantenimiento (opcional)

La Lambda lee de la cola `urbanmove-maintenance-detection` los `RideFinished` (la suscripción filtra por `eventType`, así que no recibe otros eventos) y, si la batería quedó por debajo de `low_battery_threshold` (20 por defecto; si cambias `LOW_BATTERY_THRESHOLD` en compose, pasa el mismo valor con `-var low_battery_threshold=...` para que availability y la Lambda no discrepen), publica `VehicleBatteryLow` en el bus; `maintenance-orders` lo consume y abre la orden (ver [ADR-011](../../docs/adr-011-lambda-deteccion-mantenimiento.md)). No necesita secretos:

```
./mvnw package -pl lambdas/detection -am -DskipTests
cd infra/terraform
terraform apply -var-file=localstack.tfvars -var deploy_detection_lambda=true
```

La cola existe siempre (está en `consumers`); sin la Lambda, los `RideFinished` simplemente se acumulan en ella y se procesan al desplegarla. Para comprobarlo, termina un viaje con la batería por debajo del umbral y mira la orden:

```
docker logs urbanmove-maintenance-orders --since 3m | grep VehicleBatteryLow
```

Los mensajes que la Lambda no puede procesar acaban, tras 3 intentos, en `urbanmove-maintenance-detection-dlq`. Parar la Lambda (`-var deploy_detection_lambda=false`) es el fallo controlado del ADR-011: los viajes siguen terminando, pero no se abren órdenes hasta que vuelve.

### Lambda de refinado del Data Lake (opcional)

EventBridge la ejecuta cada minuto. Lee la capa `raw/`, la valida y deduplica en `trusted/` y construye en `curated/` los hechos de demanda, viajes, reservas, mantenimiento y operaciones (ver [ADR-013](../../docs/adr-013-capas-data-lake-y-data-marts.md)). Cada ejecución reconstruye los últimos `refinement_lookback_days` días (2 por defecto: ayer y hoy), de modo que repetirla deja el mismo resultado y un evento que llega tarde entra en la ejecución siguiente. No necesita secretos:

```
./mvnw package -pl lambdas/refinement -am -DskipTests
cd infra/terraform
terraform apply -var-file=localstack.tfvars -var deploy_ingest_lambda=true -var deploy_refinement_lambda=true
```

Para comprobarlo, genera algún viaje o reserva y mira el lago pasado un minuto:

```
docker exec urbanmove-localstack awslocal s3 ls s3://urbanmove-datalake/trusted/ --recursive
docker exec urbanmove-localstack awslocal s3 ls s3://urbanmove-datalake/curated/ --recursive
```

Los eventos que no pasan la validación no se pierden: se listan con su motivo en `quarantine/event_date=AAAA-MM-DD/rejected.jsonl`. Para recalcular un periodo concreto (por ejemplo, tras cambiar una regla) se invoca la función a mano con un rango de hasta 31 días:

```
docker exec urbanmove-localstack awslocal lambda invoke --function-name urbanmove-datalake-refinement --cli-binary-format raw-in-base64-out --payload '{"fromDate":"2026-11-20","toDate":"2026-11-29"}' /tmp/out.json
```

### Lambda de data marts (opcional)

También cada minuto: lee `curated/` y sustituye la ventana reciente de cada mart en Analytics con `PUT /api/v1/analytics/marts/{mart}` (los cinco: demanda, viajes, reservas, mantenimiento y operaciones). Como la Lambda de expiración, firma un token de servicio con el secreto JWT y no toca la base de datos de Analytics. Necesita que analytics esté levantado (perfil `apps` de compose) y que la Lambda de refinado ya haya dejado su marca en el lago: el `dataUpTo` de cada ventana es esa marca, así que si el refinado se para, Analytics lo refleja y la Lambda de marts no inventa un dato fresco.

```
./mvnw package -pl lambdas/marts -am -DskipTests
cd infra/terraform
terraform apply -var-file=localstack.tfvars -var deploy_ingest_lambda=true -var deploy_refinement_lambda=true \
  -var deploy_marts_lambda=true -var jwt_secret=$env:JWT_SECRET
```

`jwt_secret` debe ser el mismo `JWT_SECRET` de compose, y se pasa por variable de entorno, nunca en un fichero. Para ver el resultado pasado un par de minutos (token ADMIN de un login):

```
curl -H "Authorization: Bearer <token>" "http://localhost:8090/api/v1/analytics/demand?windowMinutes=60"
```

Los otros cuatro (`rides`, `reservations`, `maintenance` y `operations`) se consultan igual, con `from` y `to` en ISO 8601 UTC (por ejemplo `.../analytics/maintenance?from=2026-11-20T00:00:00Z&to=2026-11-22T00:00:00Z`). `GET /api/v1/analytics/marts` muestra cuándo se actualizó cada uno y hasta qué dato (`dataUpTo`).

La URL de analytics (`analytics_url`) es `http://analytics:8090` por defecto, el nombre del servicio en la red de compose. Si la escritura falla, la invocación consta como fallida en los logs de la Lambda; la del minuto siguiente repite la misma ventana.

### Lambda de recolocación (opcional)

Cada 5 minutos pide a analytics la demanda de la última hora (`GET /api/v1/analytics/demand`) y a availability los vehículos disponibles por zona y tipo. Si una zona tiene más de 10 peticiones de un tipo y menos de 3 disponibles, publica `DemandHotspotDetected` y relocation-orders abre la orden (ver [ADR-012](../../docs/adr-012-lambda-recolocacion.md)). Firma un token de servicio `svc-relocation` con el secreto JWT. Necesita la cadena del Data Lake desplegada (ingesta, refinado y marts) y analytics, availability y relocation-orders levantados: si el `dataUpTo` del mart de demanda tiene más de 30 minutos, no decide nada.

```
./mvnw package -pl lambdas/relocation -am -DskipTests
cd infra/terraform
terraform apply -var-file=localstack.tfvars -var deploy_ingest_lambda=true -var deploy_refinement_lambda=true \
  -var deploy_marts_lambda=true -var deploy_relocation_lambda=true -var jwt_secret=$env:JWT_SECRET
```

Para la demo se pueden bajar los umbrales sin recompilar: `-var relocation_requests_above=2 -var relocation_available_below=3`. Las URLs de analytics y availability son `http://analytics:8090` y `http://availability:8083` por defecto (`analytics_url`, `availability_url`). Si analytics o availability fallan, la invocación consta como fallida y no se reintenta (`maximum_retry_attempts = 0`): la ejecución de 5 minutos después vuelve a calcularlo todo.

## En AWS Academy

1. Inicia el lab y copia las credenciales de *AWS Details* (incluido el `session token`) en variables de entorno de tu terminal:
   ```
   # PowerShell
   $env:AWS_ACCESS_KEY_ID="..."
   $env:AWS_SECRET_ACCESS_KEY="..."
   $env:AWS_SESSION_TOKEN="..."
   ```
2. Ejecuta:
   ```
   cd infra/terraform
   terraform init
   terraform plan
   terraform apply
   ```
   Sin `-var-file`, `use_localstack` vale `false` y se usa AWS real, en `us-east-1` por defecto. Si tu lab usa otra región, añade `-var aws_region=us-west-2`.
3. Las credenciales caducan al terminar la sesión del lab, y los recursos pueden pararse o borrarse. Al empezar de nuevo, `terraform plan` te dirá qué falta.
4. Al terminar, `terraform destroy`.

## Qué se sube a Git y qué no

- Se sube: los `.tf`, `localstack.tfvars` y `.terraform.lock.hcl` (lo genera `terraform init`; sirve para que todos usen la misma versión del proveedor).
- No se sube: `.terraform/`, `*.tfstate*` y cualquier `*.tfvars` con datos propios. Están en el `.gitignore`.

Antes de hacer commit: `terraform fmt -recursive` y `terraform validate`.
