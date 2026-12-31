package app.mg4dash.radio.core;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Brand normalization and known RDS PI codes shared between FM logo lookup,
 * local-city DAB+ matching, and Auto FM DAB+ -> FM fallback.
 */
public final class FmLogoBrands {
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");

    private FmLogoBrands() {}

    /** Known French national radio PI codes (for DAB+ stations without prior FM listening). */
    public static final Map<String, Integer> KNOWN_FR_PI = new HashMap<>();
    static {
        KNOWN_FR_PI.put("FRANCEINTER", 0xF201);
        KNOWN_FR_PI.put("FRANCECULTURE", 0xF202);
        KNOWN_FR_PI.put("FRANCEMUSIQUE", 0xF203);
        KNOWN_FR_PI.put("FIP", 0xF204);
        KNOWN_FR_PI.put("FRANCEINFO", 0xF206);
        KNOWN_FR_PI.put("MOUV", 0xF208);
        KNOWN_FR_PI.put("RTL", 0xF211);
        KNOWN_FR_PI.put("EUROPE1", 0xF213);
        KNOWN_FR_PI.put("RTL2", 0xF215);
        KNOWN_FR_PI.put("RMC", 0xF216);
        KNOWN_FR_PI.put("FUNRADIO", 0xF217);
        KNOWN_FR_PI.put("NOSTALGIE", 0xF218);
        KNOWN_FR_PI.put("NRJ", 0xF220);
        KNOWN_FR_PI.put("SKYROCK", 0xF214);
        KNOWN_FR_PI.put("EUROPE2", 0xF2E2);
        KNOWN_FR_PI.put("CHERIE", 0xF224);
        KNOWN_FR_PI.put("CHERIEFM", 0xF224);
        KNOWN_FR_PI.put("OUIFM", 0xF21D);
        KNOWN_FR_PI.put("OUI", 0xF21D);
        KNOWN_FR_PI.put("MRADIO", 0xF225);
        KNOWN_FR_PI.put("RIREETCHANSONS", 0xF226);
        KNOWN_FR_PI.put("RFM", 0xF212);
        KNOWN_FR_PI.put("RADIOCLASSIQUE", 0xF221);
        KNOWN_FR_PI.put("BFMBUSINESS", 0xF227);
        KNOWN_FR_PI.put("AUTOROUTEINFO", 0xF222);
    }

    public static String brand(String name) {
        return brandOf(words(name));
    }

    public static String brandOf(List<String> words) {
        StringBuilder b = new StringBuilder();
        for (String w : words) b.append(w);
        String out = b.toString();
        if (out.endsWith("FM") && out.length() >= 5) {
            out = out.substring(0, out.length() - 2);
        }
        return out.length() >= 3 ? out : "";
    }

    public static List<String> words(String name) {
        List<String> out = new ArrayList<>();
        if (name == null || name.isEmpty()) return out;
        boolean ascii = true;
        int len = name.length();
        for (int i = 0; i < len; i++) {
            if (name.charAt(i) >= 128) {
                ascii = false;
                break;
            }
        }
        String norm;
        if (ascii) {
            norm = name;
        } else {
            norm = COMBINING_MARKS.matcher(Normalizer.normalize(name, Normalizer.Form.NFD))
                    .replaceAll("")
                    .toUpperCase(Locale.ROOT);
        }
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < norm.length(); i++) {
            char c = norm.charAt(i);
            if (c >= 'a' && c <= 'z') c = (char) (c - ('a' - 'A'));
            if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                cur.append(c);
            } else if (cur.length() > 0) {
                out.add(cur.toString());
                cur.setLength(0);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        while (out.size() > 1 && "DAB".equals(out.get(out.size() - 1))) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    public static String piHex(int pi) {
        return String.format(Locale.ROOT, "%04X", pi & 0xFFFF);
    }

    public static boolean fmBand(int khz) {
        return khz >= 64000 && khz <= 108000;
    }

    public static Integer knownPi(String name) {
        String b = brand(name);
        return KNOWN_FR_PI.get(b);
    }
}
