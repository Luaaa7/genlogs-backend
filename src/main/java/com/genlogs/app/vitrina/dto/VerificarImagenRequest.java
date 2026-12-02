package com.genlogs.app.vitrina.dto;

import com.genlogs.app.vitrina.FuenteImagen;
import jakarta.validation.constraints.NotNull;

/**
 * Verifica una foto que ya está en el producto (por ejemplo, subida desde el catálogo de repuestos):
 * quien la verifica confirma que es propia y corresponde al repuesto (RF-79). No se vuelve a subir.
 */
public record VerificarImagenRequest(
        @NotNull(message = "Indica de dónde es la foto: recepción, proveedor o cliente") FuenteImagen fuente) {
}
