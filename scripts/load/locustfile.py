"""Prueba de carga de UrbanMove con Locust (extra del enunciado, sección 15).

Ataca el gateway, como lo haría la web, con tres tipos de usuario:

* RiderUser (peso 10): un usuario final que consulta vehículos, reserva, inicia y finaliza viajes, cancela reservas
  y, a veces, compite con los demás por el mismo vehículo.
* AdminUser (peso 1): el dashboard, que consulta Analytics cada pocos segundos.

Qué se espera de un sistema correcto bajo carga (y qué cuenta como fallo):

* Reservar un vehículo que otro acaba de coger responde 409: es el comportamiento correcto de la reserva atómica
  (ADR-002) y no se cuenta como fallo; se cuenta aparte y sale en el resumen final.
* Cualquier 5xx, un 4xx inesperado o un timeout sí es fallo. Con la opción --exit-code-on-error (o el criterio de
  abajo) la ejecución termina con código distinto de 0 si más de LOAD_MAX_FAIL_RATIO (1 % por defecto) de las
  peticiones fallan, o si el percentil 95 supera LOAD_MAX_P95_MS (sin límite por defecto).

Antes de empezar, el propio test crea LOAD_VEHICLES vehículos (LOAD-0001…) con el ADMIN del .env y espera a que lleguen
a Availability; si ya existen, los deja como están. Sin vehículos de sobra, la mayoría de las reservas serían 409.

Uso: ver docs/prueba-de-carga.md.
"""

import collections
import os
import random
import threading
import time
import uuid
from pathlib import Path

import requests
from locust import HttpUser, between, events, task
from locust.runners import WorkerRunner

ZONES = ("zone-centro", "zone-norte")  # solo las que permiten aparcar: zone-sur da 422 al finalizar
PASSWORD = "password123"
VEHICLE_COUNT = int(os.getenv("LOAD_VEHICLES", "40"))
MAX_FAIL_RATIO = float(os.getenv("LOAD_MAX_FAIL_RATIO", "0.01"))
MAX_P95_MS = float(os.getenv("LOAD_MAX_P95_MS", "0"))  # 0 = sin límite

counters = collections.Counter()
counters_lock = threading.Lock()


def count(name):
    with counters_lock:
        counters[name] += 1


def env_value(name):
    """Variable de entorno o, si no está, la del .env de la raíz del repositorio (sin mostrarla)."""
    value = os.getenv(name)
    if value:
        return value
    env_file = Path(__file__).resolve().parents[2] / ".env"
    if env_file.is_file():
        for line in env_file.read_text(encoding="utf-8").splitlines():
            if line.startswith(name + "="):
                return line.split("=", 1)[1].strip().strip("\"'")
    return ""


def admin_credentials():
    email = env_value("LOAD_ADMIN_EMAIL") or env_value("BOOTSTRAP_ADMIN_EMAIL")
    password = env_value("LOAD_ADMIN_PASSWORD") or env_value("BOOTSTRAP_ADMIN_PASSWORD")
    if not email or not password:
        raise RuntimeError("Faltan BOOTSTRAP_ADMIN_EMAIL y BOOTSTRAP_ADMIN_PASSWORD (entorno o .env)")
    return email, password


def admin_token(host):
    email, password = admin_credentials()
    response = requests.post(f"{host}/api/v1/identity/login", json={"email": email, "password": password}, timeout=10)
    response.raise_for_status()
    return response.json()["token"]


@events.test_start.add_listener
def prepare_vehicles(environment, **_):
    """Crea los vehículos de la prueba (solo en el proceso que no es un worker) y espera a que lleguen a Availability."""
    if isinstance(environment.runner, WorkerRunner):
        return
    try:
        create_vehicles(environment.host.rstrip("/"))
    except Exception as error:  # sin vehículos la prueba no mide nada útil: se aborta en vez de seguir
        print(f"ERROR en la preparación: {error}")
        environment.process_exit_code = 1
        environment.runner.quit()


def create_vehicles(host):
    headers = {"Authorization": f"Bearer {admin_token(host)}", "X-Correlation-Id": "load-setup"}
    created = []
    for i in range(1, VEHICLE_COUNT + 1):
        body = {
            "vehicleType": "SCOOTER" if i % 2 else "BIKE",
            "serialNumber": f"LOAD-{i:04d}",
            "model": "Prueba de carga",
            "purchaseDate": "2026-10-01",
            "zoneId": ZONES[i % len(ZONES)],
        }
        response = requests.post(f"{host}/api/v1/inventory/vehicles", json=body, headers=headers, timeout=10)
        if response.status_code == 201:
            created.append(response.json()["vehicleId"])
        elif response.status_code != 409:  # 409: ya existía de otra ejecución
            raise RuntimeError(f"No se pudo crear LOAD-{i:04d}: {response.status_code} {response.text}")
    # Un vehículo nuevo llega a Availability por eventos (inventory → SNS → SQS): no aparece al instante.
    deadline = time.time() + 60
    pending = set(created)
    while pending and time.time() < deadline:
        for vehicle_id in list(pending):
            if requests.get(f"{host}/api/v1/availability/{vehicle_id}", headers=headers, timeout=10).status_code == 200:
                pending.discard(vehicle_id)
        time.sleep(1)
    if pending:
        raise RuntimeError(f"{len(pending)} vehículos no han llegado a Availability en 60 s")
    print(f"Vehículos de la prueba listos: {len(created)} nuevos, {VEHICLE_COUNT - len(created)} ya existían")


@events.test_stop.add_listener
def print_summary(environment, **_):
    reserve_ok, conflicts = counters["reservas_201"], counters["reservas_409"]
    attempts = reserve_ok + conflicts
    print("\n=== Resumen de UrbanMove ===")
    print(f"Viajes completados (reserva → inicio → fin): {counters['viajes_completados']}")
    print(f"Reservas creadas: {reserve_ok} · rechazadas por vehículo ya cogido (409, esperado): {conflicts}")
    if attempts:
        print(f"  {100 * conflicts / attempts:.1f} % de las reservas perdieron la carrera por un vehículo")
    race_wins, race_losses = counters["carrera_gana"], counters["carrera_pierde"]
    if race_wins or race_losses:
        print(f"Carrera por el mismo vehículo: {race_wins} ganadoras, {race_losses} perdedoras (409)")
    print(f"Consultas sin vehículos disponibles: {counters['sin_vehiculos']}")


@events.quitting.add_listener
def check_thresholds(environment, **_):
    total = environment.stats.total
    if total.num_requests and total.fail_ratio > MAX_FAIL_RATIO:
        print(f"CRITERIO NO CUMPLIDO: fallan el {100 * total.fail_ratio:.2f} % de las peticiones (límite {100 * MAX_FAIL_RATIO:.2f} %)")
        environment.process_exit_code = 1
    p95 = total.get_response_time_percentile(0.95)
    if MAX_P95_MS and total.num_requests and p95 > MAX_P95_MS:
        print(f"CRITERIO NO CUMPLIDO: percentil 95 de {p95:.0f} ms (límite {MAX_P95_MS:.0f} ms)")
        environment.process_exit_code = 1


class UrbanMoveUser(HttpUser):
    abstract = True

    def call(self, method, path, name=None, ok=(200,), **kwargs):
        """Petición con X-Correlation-Id propio (se puede seguir con scripts/rastrear.sh). Devuelve la respuesta o None."""
        self.step += 1
        headers = kwargs.pop("headers", {})
        headers["X-Correlation-Id"] = f"load-{self.tag}-{self.step}"
        with self.client.request(method, path, name=name or path, headers=headers, catch_response=True, **kwargs) as response:
            if response.status_code in ok:
                response.success()
            else:
                response.failure(f"{response.status_code}: {response.text[:200]}")
            return response

    def login(self, email, password):
        response = self.call("POST", "/api/v1/identity/login", json={"email": email, "password": password})
        if response.status_code != 200:
            return False
        self.client.headers["Authorization"] = f"Bearer {response.json()['token']}"
        return True


class RiderUser(UrbanMoveUser):
    weight = 10
    wait_time = between(1, 3)

    def on_start(self):
        self.tag = uuid.uuid4().hex[:8]
        self.step = 0
        self.email = f"load-{self.tag}@urbanmove.test"
        # El hash BCrypt hace que registrarse y entrar sean las operaciones más caras: se hacen una vez por usuario.
        response = self.call("POST", "/api/v1/identity/register", json={"email": self.email, "password": PASSWORD}, ok=(201,))
        self.ready = response.status_code == 201 and self.login(self.email, PASSWORD)

    def available(self, zone=None):
        zone = zone or random.choice(ZONES)
        response = self.call("GET", f"/api/v1/availability?zoneId={zone}", name="/api/v1/availability?zoneId=[zona]")
        if response.status_code != 200:
            return []
        vehicles = response.json()
        if not vehicles:
            count("sin_vehiculos")
        return vehicles

    def reserve(self, vehicle_id):
        """Devuelve el reservationId, o None si el vehículo ya no estaba libre (409) u ocurrió un error."""
        response = self.call("POST", "/api/v1/reservations", name="/api/v1/reservations (reservar)",
                             json={"vehicleId": vehicle_id}, ok=(201, 409))
        if response.status_code == 201:
            count("reservas_201")
            return response.json()["reservationId"]
        if response.status_code == 409:
            count("reservas_409")
        return None

    @task(5)
    def browse(self):
        if self.ready:
            self.available()

    @task(3)
    def ride(self):
        """Flujo completo del usuario: reservar, confirmar, iniciar el viaje y finalizarlo en la otra zona."""
        if not self.ready:
            return
        zone = random.choice(ZONES)
        vehicles = self.available(zone)
        if not vehicles:
            return
        vehicle_id = random.choice(vehicles)["vehicleId"]
        reservation_id = self.reserve(vehicle_id)
        if not reservation_id:
            return
        self.call("POST", f"/api/v1/reservations/{reservation_id}/confirm", name="/api/v1/reservations/[id]/confirm")
        start = self.call("POST", "/api/v1/rides/start", name="/api/v1/rides/start", ok=(201,),
                          json={"vehicleId": vehicle_id, "reservationId": reservation_id})
        if start.status_code != 201:
            # No se deja la reserva colgada: bloquearía el vehículo hasta que la Lambda de expiración la cierre.
            self.call("POST", f"/api/v1/reservations/{reservation_id}/cancel", name="/api/v1/reservations/[id]/cancel")
            return
        time.sleep(random.uniform(0.5, 2))  # el viaje dura un momento
        destination = next(z for z in ZONES if z != zone)
        finish = self.call("POST", f"/api/v1/rides/{start.json()['rideId']}/finish", name="/api/v1/rides/[id]/finish",
                           json={"destinationZoneId": destination})
        if finish.status_code == 200:
            count("viajes_completados")

    @task(1)
    def reserve_and_cancel(self):
        if not self.ready:
            return
        vehicles = self.available()
        if vehicles:
            reservation_id = self.reserve(random.choice(vehicles)["vehicleId"])
            if reservation_id:
                self.call("POST", f"/api/v1/reservations/{reservation_id}/cancel", name="/api/v1/reservations/[id]/cancel")

    @task(1)
    def race(self):
        """Todos los usuarios que llegan aquí van a por el mismo vehículo (el primero por id). Solo uno puede ganar."""
        if not self.ready:
            return
        vehicles = sorted(self.available("zone-centro"), key=lambda v: v["vehicleId"])
        if not vehicles:
            return
        reservation_id = self.reserve(vehicles[0]["vehicleId"])
        if reservation_id:
            count("carrera_gana")
            self.call("POST", f"/api/v1/reservations/{reservation_id}/cancel", name="/api/v1/reservations/[id]/cancel")
        else:
            count("carrera_pierde")


class AdminUser(UrbanMoveUser):
    """El dashboard: consulta Analytics cada pocos segundos (no toca los servicios operacionales)."""

    weight = 1
    wait_time = between(3, 6)

    def on_start(self):
        self.tag = "admin-" + uuid.uuid4().hex[:6]
        self.step = 0
        email, password = admin_credentials()
        self.ready = self.login(email, password)

    @task(3)
    def overview(self):
        if self.ready:
            self.call("GET", "/api/v1/analytics/overview")

    @task(2)
    def demand(self):
        if self.ready:
            self.call("GET", "/api/v1/analytics/demand?windowMinutes=60")

    @task(1)
    def system_health(self):
        if self.ready:
            self.call("GET", "/api/v1/analytics/system-health")

    @task(1)
    def marts(self):
        if self.ready:
            self.call("GET", "/api/v1/analytics/marts")
