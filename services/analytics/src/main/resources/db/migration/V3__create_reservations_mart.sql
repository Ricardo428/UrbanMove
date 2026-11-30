-- Data mart de reservas (docs/apis/api-analytics.md, sección 4): reservas por día de creación, zona y tipo de recurso, y
-- cómo terminaron. Las pendientes (created - used - cancelled - expired) y la tasa de caducidad se derivan al
-- consultar. Lo escribe la Lambda de data marts por ventanas de días enteros UTC (PUT /api/v1/analytics/marts/reservations).
CREATE TABLE mart_reservations (
    day          DATE        NOT NULL,
    zone_id      VARCHAR(64) NOT NULL,
    vehicle_type VARCHAR(16) NOT NULL,
    created      INTEGER     NOT NULL,
    used         INTEGER     NOT NULL,
    cancelled    INTEGER     NOT NULL,
    expired      INTEGER     NOT NULL,
    PRIMARY KEY (day, zone_id, vehicle_type),
    -- UNKNOWN: reservas anteriores a que VehicleReserved llevara vehicleType
    CONSTRAINT mart_reservations_vehicle_type_valid CHECK (vehicle_type IN ('BIKE', 'SCOOTER', 'UNKNOWN')),
    -- Una reserva solo termina de una manera: las resueltas nunca superan a las creadas
    CONSTRAINT mart_reservations_counts_valid CHECK (
        used >= 0 AND cancelled >= 0 AND expired >= 0 AND used + cancelled + expired <= created)
);
