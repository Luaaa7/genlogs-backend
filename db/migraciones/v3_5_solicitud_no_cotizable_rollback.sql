-- ============================================================================
-- Vuelta atrás de v3_5_solicitud_no_cotizable.sql.
-- Se pierde el motivo y el mensaje. El evento NO_COTIZABLE pasa a ESTADO.
-- El CHECK de tipos vuelve a incluir PLAZO_AUTO, que ya usa la aplicación.
-- ============================================================================

BEGIN;

UPDATE public.solicitud_evento
   SET tipo_evento = 'ESTADO'
 WHERE tipo_evento = 'NO_COTIZABLE';

ALTER TABLE public.solicitud_evento DROP CONSTRAINT IF EXISTS ck_solicitud_evento_tipo;
ALTER TABLE public.solicitud_evento ADD CONSTRAINT ck_solicitud_evento_tipo
    CHECK (tipo_evento IN ('CREADA', 'ESTADO', 'PAUSA', 'REANUDA',
                           'RECLASIFICA', 'REASIGNA', 'EDICION', 'PLAZO_AUTO'));

ALTER TABLE public.solicitud_cotizacion DROP CONSTRAINT IF EXISTS ck_solicitud_motivo_no_cotizable;

ALTER TABLE public.solicitud_cotizacion
    DROP COLUMN IF EXISTS mensaje_cliente;

ALTER TABLE public.solicitud_cotizacion
    DROP COLUMN IF EXISTS motivo_no_cotizable;

COMMIT;
