package com.travel.insurance.publicpurchase;

import com.travel.insurance.config.PublicPurchaseProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Development stand-in until the real eTA source is wired in. With {@code app.public-purchase.eta.simulate}
 * (default) every passport holds a simulated paid eTA, for demos. Otherwise only passports listed in
 * {@code app.public-purchase.eta.stub-paid-passports} do and everything else is {@code NOT_FOUND}. Replace by providing another {@link EtaVerificationClient} bean.
 */
@Component
@RequiredArgsConstructor
public class StubEtaVerificationClient implements EtaVerificationClient {

    private final PublicPurchaseProperties properties;

    @Override
    public EtaResult verify(String passportNumber, String nationality) {
        if (properties.getEta().isSimulate()) {
            return new EtaResult(true, "SIM-ETA-" + passportNumber.toUpperCase(Locale.ROOT));
        }
        boolean paid = properties.getEta().getStubPaidPassports().stream()
                .anyMatch(p -> p.trim().equalsIgnoreCase(passportNumber));
        return new EtaResult(paid, paid ? "STUB-ETA-" + passportNumber.toUpperCase(Locale.ROOT) : null);
    }
}
