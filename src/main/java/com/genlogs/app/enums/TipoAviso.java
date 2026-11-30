package com.genlogs.app.enums;

/**
 * notificacion.tipo (v3_2_be_d.sql). La columna no tiene CHECK: si un bloque
 * necesita un tipo nuevo, lo agrega aqui en su propio PR.
 */
public enum TipoAviso {
    /** BE-C: cotizacion que supera MONTO_ALTO_VALOR_PEN (aviso al Gerente General). */
    ALTO_VALOR,
    /** BE-C: la cotización quedó APROBADA y la orden de compra no se pudo crear. */
    ORDEN_NO_CREADA,
    /** BE-C: un lote de cotizaciones pasó a VENCIDA por los 15 días. */
    COTIZACION_VENCIDA,
    /** BE-B: solicitud al 75 % de su plazo interno. */
    PLAZO_POR_VENCER,
    /** BE-B: solicitud con el plazo interno vencido. */
    PLAZO_VENCIDO,
    /** BE-D: factura vencida o recordatorio de pago. */
    FACTURA_VENCIDA,
    /** BE-D: fallo la consulta del tipo de cambio del dia. */
    TIPO_CAMBIO,
    /** BE-D: documento por vencer. */
    DOCUMENTO_POR_VENCER,
    /** BE-E: repuesto con margen fuera de rango, queda en BORRADOR (D-26). */
    MARGEN_FUERA_RANGO,
    /** BE-A: alguien pidió acceso al portal para una empresa que ya es cliente; lo activa el Jefe Adm. */
    ACCESO_PORTAL_PENDIENTE,
    /** v3.3 (L4): una fuente de búsqueda pasó a CON_ERROR o REQUIERE_VERIFICACION; aviso al Jefe Adm. */
    FUENTE_CON_ERROR,
    /** v3.4: Factiliza rechazó la clave (plan vencido, sin consultas o token inválido). Al Jefe, una vez al día. */
    FACTILIZA_SIN_PLAN,
    /** v3.4 (BPMN 4.1): el cliente pagó un comprobante en línea, o el pago necesita revisión. Al Jefe y al Contador. */
    PAGO_EN_LINEA,
    /** Entró una solicitud nueva del cliente: aviso a los Asistentes Logísticos. */
    SOLICITUD_NUEVA,
    /** El Jefe aprobó la cotización: aviso a quien la preparó. */
    COTIZACION_APROBADA,
    /** El Jefe devolvió la cotización para corregir: aviso a quien la preparó. */
    COTIZACION_DEVUELTA,
    /** El despacho pasó a ENTREGADO: aviso a la Asistente Administrativa (marcar la orden Atendida) y al Jefe Administrativo. */
    DESPACHO_ENTREGADO,
    GENERAL
}