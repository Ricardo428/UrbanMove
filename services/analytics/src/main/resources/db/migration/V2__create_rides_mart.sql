-- Data mart de viajes (docs/apis/api-analytics.md, sección 3): viajes terminados por hora de fin, zona de origen, zona de
-- destino y tipo de vehículo, con la suma de duraciones y de costes (las medias se calculan al consultar).
-- Lo escribe la Lambda de data marts por ventanas completas (PUT /api/v1/analytics/marts/rides).
CREATE TABLE mart_rides (
    bucket_start           TIMESTAMPTZ   NOT NULL,
    origin_zone_id         VARCHAR(64)   NOT NULL,
    destination_zone_id    VARCHAR(64)   NOT NULL,
    vehicle_type           VARCHAR(16)   NOT NULL,
    rides                  INTEGER       NOT NULL,
    total_duration_minutes BIGINT        NOT NULL,
    -- Los costes de rides tienen dos decimales (RideTariff), así que la suma también
    total_cost             NUMERIC(14, 2) NOT NULL,
    PRIMARY KEY (bucket_start, origin_zone_id, destination_zone_id, vehicle_type),
    -- UNKNOWN: viajes cuyo inicio no llevaba vehicleType o no está en el lago
    CONSTRAINT mart_rides_vehicle_type_valid CHECK (vehicle_type IN ('BIKE', 'SCOOTER', 'UNKNOWN')),
    CONSTRAINT mart_rides_not_negative CHECK (rides >= 0 AND total_duration_minutes >= 0 AND total_cost >= 0)
);
