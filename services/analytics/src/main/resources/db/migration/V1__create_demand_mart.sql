-- Data mart de demanda (docs/apis/api-analytics.md): peticiones de vehículo por franja de 15 minutos, zona y tipo.
-- Una petición es un VehicleReserved o un RideStarted sin reserva previa. Lo escribe la Lambda de data marts,
-- siempre por ventanas completas (PUT /api/v1/analytics/marts/demand): borrar la ventana e insertar sus filas.
CREATE TABLE mart_demand (
    bucket_start              TIMESTAMPTZ NOT NULL,
    zone_id                   VARCHAR(64) NOT NULL,
    vehicle_type              VARCHAR(16) NOT NULL,
    reservations              INTEGER     NOT NULL,
    rides_without_reservation INTEGER     NOT NULL,
    PRIMARY KEY (bucket_start, zone_id, vehicle_type),
    -- UNKNOWN: eventos anteriores a que VehicleReserved y RideStarted llevaran vehicleType
    CONSTRAINT mart_demand_vehicle_type_valid CHECK (vehicle_type IN ('BIKE', 'SCOOTER', 'UNKNOWN')),
    CONSTRAINT mart_demand_counts_not_negative CHECK (reservations >= 0 AND rides_without_reservation >= 0)
);

-- Cuándo se actualizó cada mart y hasta dónde llega. data_up_to es el instante hasta el que la última construcción
-- ha leído el Data Lake: avanza en cada construcción aunque no haya eventos nuevos y nunca retrocede.
CREATE TABLE mart_refresh (
    mart         VARCHAR(32) PRIMARY KEY,
    refreshed_at TIMESTAMPTZ NOT NULL,
    data_up_to   TIMESTAMPTZ NOT NULL,
    window_from  TIMESTAMPTZ NOT NULL,
    window_to    TIMESTAMPTZ NOT NULL,
    rows_written INTEGER     NOT NULL
);
