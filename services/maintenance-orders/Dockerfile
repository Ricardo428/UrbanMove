# Se construye desde la raíz del repo (contexto "."), porque el servicio hereda del pom raíz:
#   docker build -f services/maintenance-orders/Dockerfile -t urbanmove-maintenance-orders .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace

# 1. Solo los pom.xml. Maven necesita todos los módulos que declara el pom raíz para leer el proyecto.
#    Esta capa solo cambia cuando cambia un pom.xml, no cuando cambia el código.
COPY pom.xml .
COPY libs/common/pom.xml libs/common/
COPY libs/events-contract/pom.xml libs/events-contract/
COPY libs/messaging/pom.xml libs/messaging/
COPY services/identity/pom.xml services/identity/
COPY services/inventory/pom.xml services/inventory/
COPY services/availability/pom.xml services/availability/
COPY services/reservations/pom.xml services/reservations/
COPY services/rides/pom.xml services/rides/
COPY services/history/pom.xml services/history/
COPY services/maintenance-orders/pom.xml services/maintenance-orders/
COPY services/relocation-orders/pom.xml services/relocation-orders/
COPY services/zones/pom.xml services/zones/
COPY services/profiles/pom.xml services/profiles/
COPY services/analytics/pom.xml services/analytics/
COPY lambdas/expiration/pom.xml lambdas/expiration/
COPY lambdas/detection/pom.xml lambdas/detection/
COPY lambdas/ingestion/pom.xml lambdas/ingestion/
COPY lambdas/relocation/pom.xml lambdas/relocation/
COPY lambdas/refinement/pom.xml lambdas/refinement/
COPY lambdas/marts/pom.xml lambdas/marts/

# 2. Descarga las dependencias con un package sobre los pom.xml sin código: Maven baja exactamente lo que usará la
#    compilación real (plugins y dependencias de test incluidos, que dependency:go-offline no baja todas). Después
#    se borran los target/ vacíos y el repositorio se copia a /workspace/repository, que queda dentro de la capa:
#    así la caché de capas (la de GitHub Actions incluida) lo reutiliza mientras no cambie ningún pom.xml.
#    El cache mount solo sirve para que, en local, las once imágenes compartan las descargas.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -pl services/maintenance-orders -am -DskipTests -Dspring-boot.repackage.skip=true package \
    && find . -name target -type d -prune -exec rm -rf {} + \
    && cp -r /root/.m2/repository /workspace/repository

# 3. El código, y la compilación con las dependencias de la capa anterior.
COPY . .
RUN mvn -B -q -Dmaven.repo.local=/workspace/repository -pl services/maintenance-orders -am -DskipTests package

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 1001 app
WORKDIR /app
COPY --from=build /workspace/services/maintenance-orders/target/maintenance-orders-*.jar app.jar
USER app
EXPOSE 8092
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
