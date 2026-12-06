# Imagen de Locust para la prueba de carga (perfil "load" de docker-compose.yaml).
# La versión es la misma con la que se probó el locustfile.
FROM python:3.12-slim

RUN pip install --no-cache-dir locust==2.48.0 requests

WORKDIR /mnt/locust
EXPOSE 8089
ENTRYPOINT ["locust"]
