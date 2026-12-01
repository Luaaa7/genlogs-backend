package com.genlogs.app.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * Corrección de lo leído en el PDF de la minera. v3.4 (BPMN 3, OC_SinOC): con {@code sinOcCliente} el
 * cliente no emite OC; no se piden número ni monto y la orden se confirma con la aceptación de la cotización.
 */
@Getter
@Setter
public class ConfirmarOcRequest {

    /** v3.4: el cliente no emite OC (con DNI viene marcado en la pantalla; con RUC es opcional). */
    private Boolean sinOcCliente;

    @Size(max = 40, message = "El número de la OC del cliente admite hasta 40 caracteres")
    private String numeroOc;

    @Positive(message = "El monto de la OC del cliente debe ser mayor que cero")
    @Digits(integer = 12, fraction = 2, message = "El monto admite hasta 2 decimales")
    private BigDecimal monto;

    private LocalDate fechaEmision;

    @Pattern(regexp = "^[A-Za-z]{3}$", message = "La moneda de la OC debe ser un código de 3 letras, como PEN o USD")
    private String moneda;

    public boolean esSinOcCliente() {
        return Boolean.TRUE.equals(sinOcCliente);
    }

    /** Con OC del cliente, el número sigue siendo obligatorio. */
    @JsonIgnore
    @AssertTrue(message = "Indica el número de la OC del cliente")
    public boolean isNumeroIndicado() {
        return esSinOcCliente() || (numeroOc != null && !numeroOc.isBlank());
    }

    /** Con OC del cliente, el monto sigue siendo obligatorio. */
    @JsonIgnore
    @AssertTrue(message = "Indica el monto de la OC del cliente")
    public boolean isMontoIndicado() {
        return esSinOcCliente() || monto != null;
    }
}
