-- Un equipo se compone de personas y de vehiculos de mto-resources (docs/06-messaging.md, "Consumed: resources").
--
-- 1. Los vehiculos de un equipo sincronizado: team.*.vehicles [{id, code, main}], la lista entera en
--    cada evento, escrita detras del upsert del equipo y bajo su misma marca de agua, como sus linemen.
--    vehicle_id es el id de mto-resources, sin clave ajena: el equipo puede llegar antes que el vehiculo
--    (por eso se guarda tambien su codigo, el del evento; el de fleet_vehicle manda cuando ya llego).
--    Un evento sin la clave (un mto-resources anterior) deja el vehiculo por defecto como unico.
-- 2. El usuario de Keycloak de cada persona: person.*.userId y userEnabled (null: no se sabe).
--
-- Ninguna de las dos tablas se audita (SQL nativo), asi que no hay gemela _aud que tocar.

CREATE TABLE maintenance_team_vehicle (
    team_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    code varchar(32),
    main boolean NOT NULL DEFAULT false,
    CONSTRAINT pk_maintenance_team_vehicle PRIMARY KEY (team_id, vehicle_id),
    CONSTRAINT fk_maintenance_team_vehicle_team FOREIGN KEY (team_id) REFERENCES maintenance_team (id) ON DELETE CASCADE
);

CREATE INDEX idx_maintenance_team_vehicle_vehicle ON maintenance_team_vehicle (vehicle_id);

-- Lo que ya habia: el vehiculo por defecto de cada equipo sincronizado es, hasta su proximo evento, su unico vehiculo.
INSERT INTO maintenance_team_vehicle (team_id, vehicle_id, code, main)
SELECT id, default_vehicle_id, left(vehicle, 32), true
  FROM maintenance_team
 WHERE source_entity_id IS NOT NULL AND default_vehicle_id IS NOT NULL;

ALTER TABLE crew_person
    ADD COLUMN user_id varchar(64),
    ADD COLUMN user_enabled boolean;
