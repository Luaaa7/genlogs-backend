-- ============================================================================
-- GenLogS v3.5 · Solicitud que no se puede cotizar
-- Archivo : db/migraciones/v3_5_solicitud_no_cotizable.sql
--
-- Corre en Supabase ANTES de desplegar (ddl-auto=validate).
-- Idempotente, dentro de una transacción.
--
-- motivo_no_cotizable es la categoría interna. mensaje_cliente es el texto
-- que ve el portal. Los dos quedan vacíos hasta que alguien la marca.
-- El evento NO_COTIZABLE se suma a los tipos que ya escribe la aplicación,
-- incluido PLAZO_AUTO.
-- ============================================================================

BEGIN;

ALTER TABLE public.solicitud_cotizacion
    ADD COLUMN IF NOT EXISTS motivo_no_cotizable VARCHAR(30);

ALTER TABLE public.solicitud_cotizacion
    ADD COLUMN IF NOT EXISTS mensaje_cliente VARCHAR(500);

ALTER TABLE public.solicitud_cotizacion DROP CONSTRAINT IF EXISTS ck_solicitud_motivo_no_cotizable;
ALTER TABLE public.solicitud_cotizacion ADD CONSTRAINT ck_solicitud_motivo_no_cotizable
    CHECK (motivo_no_cotizable IS NULL OR motivo_no_cotizable IN (
        'PRODUCTO_NO_ENCONTRADO', 'SIN_PROVEEDOR', 'NO_IMPORTABLE',
        'DESCONTINUADO', 'CLIENTE_NO_RESPONDE', 'OTRO'));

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
                           'RECLASIFICA', 'REASIGNA', 'EDICION', 'PLAZO_AUTO', 'NO_COTIZABLE'));

COMMIT;
