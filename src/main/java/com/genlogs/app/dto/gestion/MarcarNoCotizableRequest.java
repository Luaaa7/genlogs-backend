package com.genlogs.app.dto.gestion;

/** Marca la solicitud como no cotizable. El motivo es interno; el mensaje lo ve el cliente. */
public record MarcarNoCotizableRequest(String motivo, String mensajeCliente) {
}
