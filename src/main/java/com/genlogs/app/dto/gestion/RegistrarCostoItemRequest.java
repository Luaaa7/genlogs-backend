package com.genlogs.app.dto.gestion;

import java.math.BigDecimal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Costo hallado para un ítem, sin URL. Flete, seguro y aduana van en soles.
 * tipoCambio hace falta cuando la moneda no es PEN.
 * fuente: Proveedor local, eBay, Amazon, AliExpress, Alibaba u Otro.
 * Si es Otro, fuenteDetalle lleva el nombre libre.
 */
public record RegistrarCostoItemRequest(
        @NotBlank(message = "Indica la fuente") String fuente,
        @Size(max = 80, message = "El nombre de la fuente no puede pasar de 80 caracteres") String fuenteDetalle,
        @NotNull(message = "El precio es obligatorio")
        @Positive(message = "El precio debe ser mayor a cero") BigDecimal precio,
        @NotBlank(message = "La moneda es obligatoria")
        @Size(min = 3, max = 3, message = "La moneda debe tener 3 letras") String moneda,
        @Positive(message = "El tipo de cambio debe ser mayor a cero") BigDecimal tipoCambio,
        @PositiveOrZero(message = "El flete no puede ser negativo") BigDecimal flete,
        @PositiveOrZero(message = "El seguro no puede ser negativo") BigDecimal seguro,
        @PositiveOrZero(message = "La aduana no puede ser negativa") BigDecimal aduana,
        @NotBlank(message = "Indica el origen")
        @Pattern(regexp = "NACIONAL|IMPORTADO", message = "El origen debe ser NACIONAL o IMPORTADO") String origen) {
}
