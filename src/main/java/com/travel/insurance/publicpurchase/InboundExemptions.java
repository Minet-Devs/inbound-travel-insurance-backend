package com.travel.insurance.publicpurchase;

import com.travel.insurance.visitor.TravellerCategory;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;

import static com.travel.insurance.publicpurchase.PassportType.DIPLOMATIC;
import static com.travel.insurance.publicpurchase.PassportType.OFFICIAL;
import static com.travel.insurance.publicpurchase.PassportType.SERVICE;
import static com.travel.insurance.publicpurchase.PassportType.SPECIAL;

/** Who is exempt from the Kenyan eTA and/or the Inbound Travel Health Insurance Cover. Nationalities are ISO alpha-3. */
final class InboundExemptions {

    /** East African partner states: exempt from both the eTA and the cover. */
    static final Set<String> COVER_EXEMPT_NATIONALITIES = Set.of("KEN", "BDI", "COD", "RWA", "SSD", "TZA", "UGA");

    /** Exempt from the eTA for stays of up to {@link #ETA_EXEMPT_MAX_STAY_DAYS} days, but must buy the cover. */
    static final Set<String> ETA_EXEMPT_SHORT_STAY_NATIONALITIES = Set.of(
            "BRB", "BLZ", "BWA", "BRN", "CYP", "DMA", "ERI", "SWZ", "ETH", "FJI", "GMB", "GHA", "GRD", "GUY", "JAM",
            "KIR", "LSO", "MYS", "MDV", "MWI", "MUS", "MOZ", "NAM", "NRU", "PNG", "COM", "WSM", "SMR", "SLE", "SGP",
            "SLB", "ZAF", "KNA", "LCA", "VCT", "BHS", "TON", "TTO", "COG", "TUV", "VUT", "ZMB", "ZWE",
            "DZA", "AGO", "BEN", "BFA", "CPV", "CMR", "CAF", "TCD", "CIV", "DJI", "EGY", "GNQ", "GAB", "GIN", "GNB",
            "LBR", "MDG", "MLI", "MRT", "MAR", "NER", "NGA", "STP", "SEN", "SYC", "SDN", "TGO", "TUN");

    static final int ETA_EXEMPT_MAX_STAY_DAYS = 90;
    static final int RE_ENTRY_PASS_MAX_MONTHS = 3;

    /** Passports exempt from both the eTA and the cover, by nationality. */
    static final Map<String, Set<PassportType>> COVER_EXEMPT_PASSPORTS = Map.of(
            "IRN", Set.of(DIPLOMATIC, SERVICE),
            "TUR", Set.of(DIPLOMATIC, OFFICIAL, SPECIAL, SERVICE),
            "BRA", Set.of(DIPLOMATIC, OFFICIAL, SERVICE),
            "IND", Set.of(DIPLOMATIC, OFFICIAL, SERVICE),
            "CHN", Set.of(DIPLOMATIC, OFFICIAL, SERVICE));

    private InboundExemptions() {
    }

    static boolean isPassportExempt(String nationality, PassportType passportType) {
        return passportType != null
                && COVER_EXEMPT_PASSPORTS.getOrDefault(nationality, Set.of()).contains(passportType);
    }

    static boolean isEtaExempt(String nationality, TravellerCategory category, LocalDate dateIn, LocalDate dateOut) {
        if (COVER_EXEMPT_NATIONALITIES.contains(nationality)) {
            return true;
        }
        if (category == TravellerCategory.RE_ENTRY_PASS) {
            if (!dateOut.isAfter(dateIn.plusMonths(RE_ENTRY_PASS_MAX_MONTHS))) {
                return true;
            }
        } else if (category != null) {
            return true;
        }
        return ETA_EXEMPT_SHORT_STAY_NATIONALITIES.contains(nationality)
                && ChronoUnit.DAYS.between(dateIn, dateOut) <= ETA_EXEMPT_MAX_STAY_DAYS;
    }
}
