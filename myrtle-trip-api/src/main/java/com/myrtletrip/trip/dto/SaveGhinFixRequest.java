package com.myrtletrip.trip.dto;

import java.math.BigDecimal;

public class SaveGhinFixRequest {

    private BigDecimal differential;
    private String partialRoundSignature;

    public String getPartialRoundSignature() { return partialRoundSignature; }
    public void setPartialRoundSignature(String signature) { this.partialRoundSignature = signature; }

    public BigDecimal getDifferential() {
        return differential;
    }

    public void setDifferential(BigDecimal differential) {
        this.differential = differential;
    }
}
