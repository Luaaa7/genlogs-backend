package com.genlogs.app.dto;

import lombok.Getter;
import lombok.Setter;

/** Motivo al decidir desde el portal. Obligatorio al pedir cambios o no aceptar. El N.º de OC solo aplica al aprobar (RUC). */
@Getter
@Setter
public class DecisionPortalRequest {

    private String motivo;
    /** N.º de la OC de la minera. Lo ignora el rechazo. */
    private String numeroOcCliente;
}
