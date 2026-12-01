-- Data mart de operaciones (docs/apis/api-analytics.md, sección 6): por día, zona y tipo de recurso, zonas con demanda
-- no atendida detectadas, órdenes de recolocación creadas y completadas, y los minutos que tardaron las completadas
-- cuya creación se conoce. El retraso medio se calcula al consultar (completed_delay_minutes / completed_timed).
-- Lo escribe la Lambda de data marts por ventanas de días enteros UTC (PUT /api/v1/analytics/marts/operations).
CREATE TABLE mart_operations (
    day                     DATE         NOT NULL,
    zone_id                 VARCHAR(64)  NOT NULL,
    vehicle_type            VARCHAR(16)  NOT NULL,
    hotspots                INTEGER      NOT NULL,
    orders_created          INTEGER      NOT NULL,
    orders_completed        INTEGER      NOT NULL,
    -- Completadas con la creación de su orden conocida, las únicas que tienen retraso
    completed_timed         INTEGER      NOT NULL,
    completed_delay_minutes BIGINT       NOT NULL,
    PRIMARY KEY (day, zone_id, vehicle_type),
    -- UNKNOWN: completadas cuya creación no aparece en el lago
    CONSTRAINT mart_operations_type_valid CHECK (vehicle_type IN ('BIKE', 'SCOOTER', 'UNKNOWN')),
    CONSTRAINT mart_operations_counts_valid CHECK (
        hotspots >= 0 AND orders_created >= 0 AND orders_completed >= 0 AND completed_timed >= 0
        AND completed_delay_minutes >= 0
        AND completed_timed <= orders_completed
        AND (completed_timed > 0 OR completed_delay_minutes = 0))
);
