package com.genlogs.app.enums;

/** solicitud_evento.tipo_evento (v3_2.sql). */
public enum TipoEventoSolicitud {
    CREADA,
    ESTADO,
    PAUSA,
    REANUDA,
    RECLASIFICA,
    REASIGNA,
    EDICION,
    /** El plazo pasó a IMPORTADO porque un ítem quedó importado. No suma reclasificaciones. */
    PLAZO_AUTO
}