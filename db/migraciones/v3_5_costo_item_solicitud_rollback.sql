-- ============================================================================
-- Vuelta atrás de v3_5_costo_item_solicitud.sql.
-- Se pierde el texto de "Otro", el método MANUAL pasa a URL y el evento
-- PLAZO_AUTO pasa a EDICION. No borra referencias ni solicitudes.
-- ============================================================================

BEGIN;

UPDATE public.solicitud_evento
   SET tipo_evento = 'EDICION'
 WHERE tipo_evento = 'PLAZO_AUTO';

ALTER TABLE public.solicitud_evento DROP CONSTRAINT IF EXISTS ck_solicitud_evento_tipo;
ALTER TABLE public.solicitud_evento ADD CONSTRAINT ck_solicitud_evento_tipo
    CHECK (tipo_evento IN ('CREADA', 'ESTADO', 'PAUSA', 'REANUDA',
                           'RECLASIFICA', 'REASIGNA', 'EDICION'));

UPDATE public.historial_sourcing
   SET metodo = 'URL'
 WHERE metodo = 'MANUAL';

ALTER TABLE public.historial_sourcing DROP CONSTRAINT IF EXISTS ck_historial_sourcing_metodo;
ALTER TABLE public.historial_sourcing ADD CONSTRAINT ck_historial_sourcing_metodo
    CHECK (metodo IN ('NUMERO_PARTE', 'GTIN', 'PALABRAS', 'IMAGEN', 'URL'));

UPDATE public.historial_sourcing
   SET fuente = 'PROVEEDOR'
 WHERE fuente = 'OTRO';

ALTER TABLE public.historial_sourcing DROP CONSTRAINT IF EXISTS ck_historial_sourcing_fuente_detalle;

ALTER TABLE public.historial_sourcing
    DROP COLUMN IF EXISTS fuente_detalle;

ALTER TABLE public.historial_sourcing DROP CONSTRAINT IF EXISTS ck_historial_sourcing_fuente;
ALTER TABLE public.historial_sourcing ADD CONSTRAINT ck_historial_sourcing_fuente
    CHECK (fuente IN ('MERCADO_LIBRE', 'EBAY', 'AMAZON', 'ALIEXPRESS', 'ALIBABA', 'PROVEEDOR'));

COMMIT;
