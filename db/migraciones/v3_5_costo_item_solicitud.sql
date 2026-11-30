-- ============================================================================
-- GenLogS v3.5 · Costo hallado por ítem de la solicitud
-- Archivo : db/migraciones/v3_5_costo_item_solicitud.sql
--
-- Corre en Supabase ANTES de desplegar (ddl-auto=validate).
-- Idempotente, dentro de una transacción.
--
-- historial_sourcing.fuente ya admite MERCADO_LIBRE, EBAY, AMAZON, ALIEXPRESS,
-- ALIBABA y PROVEEDOR (VARCHAR(15), v3_3.sql). Aquí se suma OTRO. El texto
-- libre de "Otro" no cabe en 15 caracteres: va en fuente_detalle.
-- El costo ingresado sin URL usa metodo MANUAL.
-- El plazo que pasa solo a IMPORTADO se anota como PLAZO_AUTO y no suma
-- reclasificaciones (eso lo hace la aplicación, no este script).
-- ============================================================================

BEGIN;

ALTER TABLE public.historial_sourcing
    ADD COLUMN IF NOT EXISTS fuente_detalle VARCHAR(80);

ALTER TABLE public.historial_sourcing DROP CONSTRAINT IF EXISTS ck_historial_sourcing_fuente;
ALTER TABLE public.historial_sourcing ADD CONSTRAINT ck_historial_sourcing_fuente
    CHECK (fuente IN ('MERCADO_LIBRE', 'EBAY', 'AMAZON', 'ALIEXPRESS', 'ALIBABA', 'PROVEEDOR', 'OTRO'));

ALTER TABLE public.historial_sourcing DROP CONSTRAINT IF EXISTS ck_historial_sourcing_fuente_detalle;
ALTER TABLE public.historial_sourcing ADD CONSTRAINT ck_historial_sourcing_fuente_detalle
    CHECK (fuente <> 'OTRO' OR (fuente_detalle IS NOT NULL AND btrim(fuente_detalle) <> ''));

-- v3_2.sql creó el CHECK de metodo sin nombre. Se busca por su definición.
DO $$
DECLARE
    restriccion RECORD;
BEGIN
    FOR restriccion IN
        SELECT conname
          FROM pg_constraint
         WHERE conrelid = 'public.historial_sourcing'::regclass
           AND contype = 'c'
           AND conname <> 'ck_historial_sourcing_metodo'
           AND pg_get_constraintdef(oid) LIKE '%(metodo)::text%'
    LOOP
        EXECUTE format('ALTER TABLE public.historial_sourcing DROP CONSTRAINT %I', restriccion.conname);
    END LOOP;
END $$;

ALTER TABLE public.historial_sourcing DROP CONSTRAINT IF EXISTS ck_historial_sourcing_metodo;
ALTER TABLE public.historial_sourcing ADD CONSTRAINT ck_historial_sourcing_metodo
    CHECK (metodo IN ('NUMERO_PARTE', 'GTIN', 'PALABRAS', 'IMAGEN', 'URL', 'MANUAL'));

DO $$
DECLARE
    restriccion RECORD;
BEGIN
    FOR restriccion IN
        SELECT conname
          FROM pg_constraint
         WHERE conrelid = 'public.solicitud_evento'::regclass
           AND contype = 'c'
           AND conname <> 'ck_solicitud_evento_tipo'
           AND pg_get_constraintdef(oid) LIKE '%tipo_evento%'
    LOOP
        EXECUTE format('ALTER TABLE public.solicitud_evento DROP CONSTRAINT %I', restriccion.conname);
    END LOOP;
END $$;

ALTER TABLE public.solicitud_evento DROP CONSTRAINT IF EXISTS ck_solicitud_evento_tipo;
ALTER TABLE public.solicitud_evento ADD CONSTRAINT ck_solicitud_evento_tipo
    CHECK (tipo_evento IN ('CREADA', 'ESTADO', 'PAUSA', 'REANUDA',
                           'RECLASIFICA', 'REASIGNA', 'EDICION', 'PLAZO_AUTO'));

COMMIT;
