package com.travel.insurance.visitor;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public class CertificateSerialNumberGenerator {

    private final VisitorRepository visitorRepository;

    public String next(String insurerName) {
        return format(insurerName, Year.now().getValue(), visitorRepository.nextCertificateSerialValue());
    }

    /** One serial per insurer name, in order, allocated with a single sequence round trip. */
    public List<String> nextBatch(List<String> insurerNames) {
        if (insurerNames.isEmpty()) {
            return List.of();
        }
        List<Long> values = new ArrayList<>(visitorRepository.nextCertificateSerialValues(insurerNames.size()));
        java.util.Collections.sort(values);
        int year = Year.now().getValue();
        List<String> serials = new ArrayList<>(insurerNames.size());
        for (int i = 0; i < insurerNames.size(); i++) {
            serials.add(format(insurerNames.get(i), year, values.get(i)));
        }
        return serials;
    }

    static String format(String insurerName, int year, long value) {
        return "%s-%d-%06d".formatted(prefix(insurerName), year, value);
    }

    static String prefix(String insurerName) {
        String firstWord = insurerName.trim().split("\\s+")[0];
        String cleaned = firstWord.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        return cleaned.isEmpty() ? "CERT" : cleaned;
    }
}
