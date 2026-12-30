-- Lo que el panel, el mapa y sus informes necesitan de mto-configuration y no se guardaba.
--
-- 1. Los nombres de los paquetes, las vias y las estaciones. Aqui solo habia ids, y un informe impreso
--    con «8» en vez de «EP6» no lo lee nadie (el id de un paquete no tiene que ver con su nombre). Es una
--    foto de solo lectura de sus tres eventos (execution-package, track y station), que ya llegaban a la
--    cola y se ignoraban. Un borrado no la toca: el nombre de lo que ya no esta sigue haciendo falta para
--    lo que se hizo sobre ello.
--
--    La escribe solo InfrastructureNameRepository, con un upsert nativo y la marca de agua dentro del
--    WHERE, como las demas fotos. No es una entidad: no se modifica por la API ni se audita.
CREATE TABLE infrastructure_name (
    kind                   varchar(30)  NOT NULL,
    source_id              bigint       NOT NULL,
    name                   varchar(255) NOT NULL,
    full_name              varchar(255),
    execution_package_id   bigint,
    source_sequence_number bigint,
    updated_at             timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT pk_infrastructure_name PRIMARY KEY (kind, source_id),
    CONSTRAINT chk_infrastructure_name_kind CHECK (kind IN ('EXECUTION_PACKAGE', 'TRACK', 'STATION')),
    CONSTRAINT chk_infrastructure_name_full_name CHECK (full_name IS NULL OR kind = 'STATION')
);

-- 2. El orden fisico de un perfil en su via y cuantas mensulas lleva. El kp solo no ordena una via: hay
--    vias con la kilometracion reiniciada (la TRACK 1 del EP11 salta del 17+967 al -0+077.96), y
--    ordenadas por kp saldrian mezcladas. Los trae el evento del perfil (orderInTrack, cantilevers); lo
--    que ya hay queda a null, que es «sin dato» y se ordena por su kp, hasta el siguiente evento de cada
--    perfil (un republicado de mto-configuration).
--
--    Van tambien a catenary_asset_aud, anulables y sin restricciones, como toda columna de una tabla
--    auditada.
ALTER TABLE catenary_asset     ADD COLUMN order_in_track   integer;
ALTER TABLE catenary_asset     ADD COLUMN cantilever_count integer;
ALTER TABLE catenary_asset_aud ADD COLUMN order_in_track   integer;
ALTER TABLE catenary_asset_aud ADD COLUMN cantilever_count integer;

-- Solo un perfil tiene orden en su via y mensulas.
ALTER TABLE catenary_asset ADD CONSTRAINT chk_catenary_asset_order_in_track
    CHECK (order_in_track IS NULL OR type = 'PROFILE');
ALTER TABLE catenary_asset ADD CONSTRAINT chk_catenary_asset_cantilever_count
    CHECK (cantilever_count IS NULL OR (type = 'PROFILE' AND cantilever_count >= 0));
