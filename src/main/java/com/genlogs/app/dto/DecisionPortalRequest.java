package com.genlogs.app.dto;

import lombok.Getter;
import lombok.Setter;

/** Motivo opcional al aprobar o rechazar desde el portal. El N.º de OC solo aplica al aprobar (RUC). */
@Getter
@Setter
public class DecisionPortalRequest {

    private String motivo;
    /** N.º de la OC de la minera. Lo ignora el rechazo. */
    private String numeroOcCliente;
}
