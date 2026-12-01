package com.genlogs.app.enums;

import com.genlogs.app.exception.BusinessException;

/** Categoría interna al marcar una solicitud como no cotizable. El cliente no la ve. */
public enum MotivoNoCotizable {
    PRODUCTO_NO_ENCONTRADO,
    SIN_PROVEEDOR,
    NO_IMPORTABLE,
    DESCONTINUADO,
    CLIENTE_NO_RESPONDE,
    OTRO;

    public static MotivoNoCotizable desde(String valor) {
        if (valor == null || valor.isBlank()) {
            throw new BusinessException("Elige el motivo");
        }
        try {
            return MotivoNoCotizable.valueOf(valor.trim());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("El motivo debe ser PRODUCTO_NO_ENCONTRADO, SIN_PROVEEDOR, "
                    + "NO_IMPORTABLE, DESCONTINUADO, CLIENTE_NO_RESPONDE u OTRO");
        }
    }
}
