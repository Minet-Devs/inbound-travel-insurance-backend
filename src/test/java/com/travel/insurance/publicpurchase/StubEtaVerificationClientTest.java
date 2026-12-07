package com.travel.insurance.publicpurchase;

import com.travel.insurance.config.PublicPurchaseProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StubEtaVerificationClientTest {

    private final PublicPurchaseProperties properties = new PublicPurchaseProperties();
    private final StubEtaVerificationClient client = new StubEtaVerificationClient(properties);

    @Test
    void simulatesAPaidEtaForEveryPassportByDefault() {
        EtaVerificationClient.EtaResult result = client.verify("a1234567", "GBR");

        assertThat(result.paid()).isTrue();
        assertThat(result.etaReference()).isEqualTo("SIM-ETA-A1234567");
    }

    @Test
    void failsClosedWhenSimulationIsOffExceptForListedPassports() {
        properties.getEta().setSimulate(false);
        properties.getEta().setStubPaidPassports(List.of("P1"));

        assertThat(client.verify("P1", "GBR").paid()).isTrue();
        assertThat(client.verify("P2", "GBR").paid()).isFalse();
    }
}
