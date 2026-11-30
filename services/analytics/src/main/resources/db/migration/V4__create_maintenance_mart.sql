-- Data mart de mantenimiento (docs/apis/api-analytics.md, sección 5): por día y motivo, detecciones de batería baja,
-- retiradas y reincorporaciones, y el tiempo fuera de servicio de las reincorporaciones cuya retirada se conoce. La media
-- de horas se calcula al consultar (out_of_service_minutes / returned_timed / 60).
-- Lo escribe la Lambda de data marts por ventanas de días enteros UTC (PUT /api/v1/analytics/marts/maintenance).
CREATE TABLE mart_maintenance (
    day                   DATE        NOT NULL,
    reason                VARCHAR(16) NOT NULL,
    detected              INTEGER     NOT NULL,
    withdrawn             INTEGER     NOT NULL,
    returned              INTEGER     NOT NULL,
    -- Reincorporaciones con la retirada de su orden conocida, las únicas que tienen duración
    returned_timed        INTEGER     NOT NULL,
    out_of_service_minutes BIGINT    NOT NULL,
    PRIMARY KEY (day, reason),
    -- UNKNOWN: reincorporaciones cuya retirada no aparece en el lago
    CONSTRAINT mart_maintenance_reason_valid CHECK (reason IN ('BATTERY_LOW', 'FAULT', 'USAGE', 'UNKNOWN')),
    CONSTRAINT mart_maintenance_counts_valid CHECK (
        detected >= 0 AND withdrawn >= 0 AND returned >= 0 AND returned_timed >= 0 AND out_of_service_minutes >= 0
        AND returned_timed <= returned
        AND (returned_timed > 0 OR out_of_service_minutes = 0))
);
