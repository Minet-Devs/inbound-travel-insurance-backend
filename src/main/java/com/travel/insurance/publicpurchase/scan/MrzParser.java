package com.travel.insurance.publicpurchase.scan;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Parser for the machine-readable zone printed at the bottom of a passport photo page: ICAO 9303 "TD3",
 * two lines of 44 characters. A port of the frontend's {@code mrz.ts}, so the browser and the server read
 * an MRZ identically.
 *
 * <p>Input is raw OCR text, so the usual confusions (O/0, I/1, S/5, B/8, «/&lt;) are fixed per field type
 * and, for the alphanumeric passport number, the ambiguous alternatives are tried until the check digit
 * agrees. Only the document-number, birth-date and expiry check digits are required: the personal-number
 * and composite checks are ignored because issuers fill that field inconsistently and OCR misreads
 * there do not affect any field we use. Names have no check digit; nationality has none either.
 */
public final class MrzParser {

    private static final int LINE = 44;
    private static final int[] WEIGHTS = {7, 3, 1};

    private static final Map<Character, Character> TO_DIGIT = Map.ofEntries(
            Map.entry('O', '0'), Map.entry('Q', '0'), Map.entry('D', '0'), Map.entry('U', '0'),
            Map.entry('I', '1'), Map.entry('L', '1'), Map.entry('T', '1'), Map.entry('Z', '2'),
            Map.entry('S', '5'), Map.entry('G', '6'), Map.entry('B', '8'));
    private static final Map<Character, Character> TO_ALPHA = Map.of(
            '0', 'O', '1', 'I', '2', 'Z', '5', 'S', '6', 'G', '8', 'B');
    private static final Map<Character, Character> AMBIGUOUS = Map.ofEntries(
            Map.entry('O', '0'), Map.entry('0', 'O'), Map.entry('I', '1'), Map.entry('1', 'I'),
            Map.entry('S', '5'), Map.entry('5', 'S'), Map.entry('B', '8'), Map.entry('8', 'B'),
            Map.entry('Z', '2'), Map.entry('2', 'Z'));

    /** Codes ICAO allows in an MRZ that are not ISO 3166 alpha-3. */
    private static final Map<String, String> ICAO_TO_ISO = Map.of(
            "D", "DEU", "GBD", "GBR", "GBN", "GBR", "GBO", "GBR", "GBP", "GBR", "GBS", "GBR", "RKS", "XKX");

    /** Loose shape of line 2 after fix-ups: number, check, nationality, DOB, check, sex, expiry, check. */
    private static final Pattern LINE2_SHAPE =
            Pattern.compile("^[A-Z0-9<]{9}[0-9<][A-Z<]{3}[0-9]{6}[0-9][MFX<][0-9]{6}[0-9]");

    private static final Pattern FILLER_LOOKALIKE = Pattern.compile("[<KLC]");

    private MrzParser() {
    }

    public static int checkDigit(String value) {
        int sum = 0;
        for (int i = 0; i < value.length(); i++) {
            sum += charValue(value.charAt(i)) * WEIGHTS[i % 3];
        }
        return sum % 10;
    }

    /** ISO alpha-3 for a 3-character MRZ nationality or issuing-state field. */
    public static String countryCode(String field) {
        String code = alphas(field).replace("<", "");
        return ICAO_TO_ISO.getOrDefault(code, code);
    }

    /** Uppercase, drop spaces, map look-alikes of "&lt;", keep only MRZ characters. */
    public static String normalizeMrzLine(String raw) {
        return raw.toUpperCase()
                .replaceAll("[«‹＜]", "<")
                .replaceAll("\\s+", "")
                .replaceAll("[^A-Z0-9<]", "");
    }

    /**
     * Finds and parses a TD3 MRZ in OCR output. Returns the best candidate (a fully check-digit-valid one
     * if any), or empty when nothing resembling an MRZ was found.
     */
    public static Optional<MrzResult> parse(String ocrText) {
        List<String> rows = new ArrayList<>();
        for (String line : ocrText.split("\\r?\\n")) {
            String normalized = normalizeMrzLine(line);
            if (normalized.length() >= 20) {
                rows.add(normalized);
            }
        }
        record Candidate(String line1, String line2) { }
        List<Candidate> candidates = new ArrayList<>();

        for (int i = 0; i < rows.size(); i++) {
            String row = rows.get(i);
            List<String> pieces = row.length() >= 80
                    ? List.of(row.substring(0, row.length() - LINE), row.substring(row.length() - LINE))
                    : List.of(row);
            String line2Raw = pieces.get(pieces.size() - 1);
            String previous = pieces.size() > 1 ? pieces.get(0) : (i > 0 ? rows.get(i - 1) : null);
            String glued = row.length() < 40 && i + 1 < rows.size() ? row + rows.get(i + 1) : null;
            for (String raw : new String[]{line2Raw, glued}) {
                if (raw == null) {
                    continue;
                }
                // Line 2 may be preceded by OCR noise; slide to where the shape fits.
                for (int offset = 0; offset <= Math.max(0, raw.length() - 28); offset++) {
                    String fixed = fixLine2(raw.substring(offset));
                    if (LINE2_SHAPE.matcher(fixed).find()) {
                        candidates.add(new Candidate(
                                previous != null && previous.startsWith("P") ? previous : null, fixed));
                        break;
                    }
                }
            }
        }

        MrzResult best = null;
        for (Candidate c : candidates) {
            Line2 l2 = parseLine2(c.line2());
            Line1 l1 = c.line1() != null ? parseLine1(c.line1()) : null;
            List<String> lines = new ArrayList<>();
            if (l1 != null) {
                lines.add(l1.line());
            }
            lines.add(l2.line());
            MrzResult result = new MrzResult(List.copyOf(lines), l2.documentNumber(), l2.nationality(),
                    l1 != null ? l1.issuingState() : "", l2.dateOfBirth(), l2.expiryDate(), l2.sex(),
                    l1 != null ? l1.surname() : "", l1 != null ? l1.givenNames() : "", l2.valid());
            if (result.valid() && (best == null || !best.valid() || (best.surname().isEmpty() && !result.surname().isEmpty()))) {
                best = result;
            } else if (best == null) {
                best = result;
            }
        }
        return Optional.ofNullable(best);
    }

    // ---- OCR fix-ups ------------------------------------------------------------------------------------

    private static int charValue(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'A' && c <= 'Z') {
            return c - 55;
        }
        return 0; // "<"
    }

    private static boolean checks(String value, char digit) {
        if (digit == '<') {
            return value.chars().allMatch(c -> c == '<') || checkDigit(value) == 0;
        }
        return Character.isDigit(digit) && checkDigit(value) == digit - '0';
    }

    private static String digits(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            out.append(c >= '0' && c <= '9' ? c : TO_DIGIT.getOrDefault(c, c));
        }
        return out.toString();
    }

    private static String alphas(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            out.append(c >= '0' && c <= '9' ? TO_ALPHA.getOrDefault(c, c) : c);
        }
        return out.toString();
    }

    private static LocalDate mrzDate(String yymmdd, boolean birth) {
        if (!yymmdd.matches("\\d{6}")) {
            return null;
        }
        int yy = Integer.parseInt(yymmdd.substring(0, 2));
        int nowYy = LocalDate.now().getYear() % 100;
        // Birth dates cannot be in the future; expiry dates are always this century.
        int century = !birth ? 2000 : (yy > nowYy ? 1900 : 2000);
        try {
            return LocalDate.of(century + yy, Integer.parseInt(yymmdd.substring(2, 4)),
                    Integer.parseInt(yymmdd.substring(4, 6)));
        } catch (DateTimeException e) {
            return null;
        }
    }

    private record DocumentNumber(String value, boolean ok) { }

    /** The passport number as read, or the nearest ambiguous variant whose check digit agrees. */
    private static DocumentNumber resolveDocumentNumber(String field, char digit) {
        if (checks(field, digit)) {
            return new DocumentNumber(field, true);
        }
        List<Integer> positions = new ArrayList<>();
        for (int i = 0; i < field.length() && positions.size() < 8; i++) {
            if (AMBIGUOUS.containsKey(field.charAt(i))) {
                positions.add(i);
            }
        }
        for (int mask = 1; mask < (1 << positions.size()); mask++) {
            char[] chars = field.toCharArray();
            for (int bit = 0; bit < positions.size(); bit++) {
                if ((mask & (1 << bit)) != 0) {
                    chars[positions.get(bit)] = AMBIGUOUS.get(chars[positions.get(bit)]);
                }
            }
            String candidate = new String(chars);
            if (checks(candidate, digit)) {
                return new DocumentNumber(candidate, true);
            }
        }
        return new DocumentNumber(field, false);
    }

    // ---- line 2 -----------------------------------------------------------------------------------------

    private static String fixLine2(String raw) {
        String s = padTo(raw);
        char sex = s.charAt(20);
        char fixedSex = (sex == 'M' || sex == 'F' || sex == 'X' || sex == '<') ? sex
                : (sex == 'H' || sex == 'N') ? 'M' : (sex == 'E' || sex == 'P') ? 'F' : '<';
        String check = digits(s.substring(9, 10));
        return s.substring(0, 9)
                + (check.matches("[0-9<]") ? check : "<")
                + alphas(s.substring(10, 13))
                + digits(s.substring(13, 20))
                + fixedSex
                + digits(s.substring(21, 28))
                + s.substring(28, 42)
                + digits(s.substring(42, 44));
    }

    private record Line2(String line, String documentNumber, String nationality, LocalDate dateOfBirth,
                         LocalDate expiryDate, MrzResult.Sex sex, boolean valid) { }

    private static Line2 parseLine2(String line) {
        DocumentNumber doc = resolveDocumentNumber(line.substring(0, 9), line.charAt(9));
        String fixed = doc.value() + line.substring(9);
        boolean dobOk = checks(fixed.substring(13, 19), fixed.charAt(19));
        boolean expiryOk = checks(fixed.substring(21, 27), fixed.charAt(27));
        LocalDate dateOfBirth = mrzDate(fixed.substring(13, 19), true);
        LocalDate expiryDate = mrzDate(fixed.substring(21, 27), false);
        char sexChar = fixed.charAt(20);
        MrzResult.Sex sex = sexChar == 'M' ? MrzResult.Sex.M : sexChar == 'F' ? MrzResult.Sex.F : MrzResult.Sex.X;
        String nationalityField = fixed.substring(10, 13).replaceFirst("^D<<", "DEU");
        boolean valid = doc.ok() && dobOk && expiryOk && dateOfBirth != null && expiryDate != null
                && nationalityField.matches("[A-Z]{3}");
        return new Line2(fixed, doc.value().replace("<", ""), countryCode(fixed.substring(10, 13)), dateOfBirth,
                expiryDate, sex, valid);
    }

    // ---- line 1 -----------------------------------------------------------------------------------------

    private record Line1(String line, String issuingState, String surname, String givenNames) { }

    private static String words(String part) {
        List<String> out = new ArrayList<>();
        for (String w : alphas(part).split("<")) {
            if (!w.isEmpty()) {
                out.add(w);
            }
        }
        return String.join(" ", out);
    }

    /**
     * Cuts a misread filler tail like "SLLCCICCLLLLLLLL": the longest suffix that starts with a filler
     * look-alike and is at least 90% look-alikes. The odd stray letter inside it is OCR noise, not a name.
     */
    private static String trimFiller(String names) {
        int cut = names.length();
        int bad = 0;
        for (int i = names.length() - 1; i >= 0; i--) {
            boolean filler = FILLER_LOOKALIKE.matcher(String.valueOf(names.charAt(i))).matches();
            if (!filler) {
                bad++;
            }
            int length = names.length() - i;
            if (length >= 6 && filler && bad <= length * 0.1) {
                cut = i;
            }
        }
        return names.substring(0, cut);
    }

    private static Line1 parseLine1(String raw) {
        String s = padTo(raw);
        // Names end where the filler starts. OCR often reads filler "<" as K, L or C, so first cut at a run
        // of three "<" (no real name has one), then drop a trailing stretch made only of "<", K, L and C.
        String names = trimFiller(s.substring(5).replaceFirst("<{3}.*$", ""))
                .replaceFirst("[<KLC]{4,}$", "")
                .replaceFirst("<[<KLC]*$", "");
        int split = names.indexOf("<<");
        String surname;
        String givenNames;
        if (split >= 0) {
            surname = words(names.substring(0, split));
            givenNames = words(names.substring(split + 2));
        } else {
            // Non-standard single "<" between surname and given names (seen on some specimens).
            String all = words(names);
            int space = all.indexOf(' ');
            surname = space < 0 ? all : all.substring(0, space);
            givenNames = space < 0 ? "" : all.substring(space + 1);
        }
        return new Line1(s, countryCode(s.substring(2, 5)), surname, givenNames);
    }

    private static String padTo(String raw) {
        StringBuilder s = new StringBuilder(raw);
        while (s.length() < LINE) {
            s.append('<');
        }
        return s.substring(0, LINE);
    }
}
