package app.mg4dash.radio.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Noms de stations à l'écran (calcul pur). Beaucoup de stations s'annoncent tout en capitales (« CHERIE FM ») : à
 * l'affichage seulement, elles sont écrites comme elles s'écrivent (« Chérie FM »). Le nom reçu reste celui qui sert
 * partout ailleurs (favoris, logos, MG4Dash).
 */
public final class Names {
    private Names() {}

    /** Noms entiers qu'aucune règle ne devine (accents, marque). */
    private static final Map<String, String> WHOLE = new HashMap<>();
    /** Mots courts qui ne sont pas des sigles, et mots français qui prennent un accent. */
    private static final Map<String, String> WORDS = new HashMap<>();
    static {
        String[] whole = { "CHERIE FM", "Chérie FM", "CHERIEFM", "Chérie FM", "FRANCEINFO", "France Info",
                "FRANCEINTER", "France Inter", "FUNRADIO", "Fun Radio", "SUDRADIO", "Sud Radio", "EUROPE1", "Europe 1",
                "EUROPE2", "Europe 2", "RIRE ET CHANSONS", "Rire & Chansons" };
        for (int i = 0; i < whole.length; i += 2) WHOLE.put(whole[i], whole[i + 1]);
        String[] words = { "FUN", "Fun", "HIT", "Hit", "SUD", "Sud", "TOP", "Top", "BIG", "Big", "HOT", "Hot", "POP", "Pop",
                "MIX", "Mix", "ONE", "One", "MAX", "Max", "THE", "The", "NEW", "New", "OLD", "Old", "LES", "Les", "LE", "Le",
                "LA", "La", "DE", "de", "DU", "du", "DES", "des", "ET", "et", "AND", "and", "OF", "of", "UND", "und",
                "CHERIE", "Chérie", "GENERATIONS", "Générations", "GENERATION", "Génération", "MEDITERRANEE", "Méditerranée" };
        for (int i = 0; i < words.length; i += 2) WORDS.put(words[i], words[i + 1]);
    }

    /** Nom à afficher : inchangé s'il a déjà des minuscules. */
    public static String pretty(String name) {
        if (name == null) return "";
        String n = name.trim();
        boolean upper = false;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.isLowerCase(c) || c > 0xFF && Character.isLetter(c)) return n;   // autre alphabet : jamais touché
            if (Character.isUpperCase(c)) upper = true;
        }
        if (!upper) return n;
        String w = WHOLE.get(n);
        if (w != null) return w;
        StringBuilder out = new StringBuilder(n.length() + 2);
        for (int i = 0; i < n.length(); ) {
            int j = i;
            while (j < n.length() && Character.isLetter(n.charAt(j))) j++;
            if (j > i) out.append(word(n.substring(i, j), out.length() == 0));
            else out.append(n.charAt(j++));
            i = j;
        }
        return out.toString();
    }

    /** Un mot en capitales : sigles (3 lettres et moins, ou sans voyelle) gardés, « …FM » garde son FM. */
    private static String word(String w, boolean first) {
        String known = WORDS.get(w);
        if (known != null) return first ? Character.toUpperCase(known.charAt(0)) + known.substring(1) : known;
        if (w.length() <= 3) return w;
        if (w.length() > 5 && w.endsWith("FM")) return word(w.substring(0, w.length() - 2), first) + "FM";
        boolean vowel = false;
        for (int i = 0; i < w.length() && !vowel; i++) vowel = "AEIOUYÀÂÄÉÈÊËÎÏÔÖÙÛÜÅØÆÁÍÓÚÃÕ".indexOf(w.charAt(i)) >= 0;
        return vowel ? w.charAt(0) + w.substring(1).toLowerCase(Locale.ROOT) : w;
    }

    private static final java.util.regex.Pattern NON_ALNUM = java.util.regex.Pattern.compile("[^\\p{L}\\p{N}]+");

    /** Initiales d'une station sans logo : le sigle s'il est court (« RTL », « E1 »), sinon l'initiale de ses deux premiers mots. */
    public static String initials(String name) {
        if (name == null) return "";
        StringBuilder out = new StringBuilder();
        int words = 0;
        for (String w : NON_ALNUM.split(name.trim())) {
            if (w.isEmpty()) continue;
            if (words == 0 && w.length() <= 4 && w.equals(w.toUpperCase(Locale.ROOT))) return w;
            out.appendCodePoint(Character.toUpperCase(w.codePointAt(0)));
            if (++words == 2) break;
        }
        return out.toString();
    }

    /**
     * Fréquence FM (« 102.3 ») ou AM (« 1206 »), avec le point comme sur l'écran de la radio d'origine. Deux décimales
     * seulement pour une station entre deux pas de 100 kHz (« 102.35 », en Italie par exemple).
     */
    public static String frequency(int khz, boolean am) {
        return am ? Integer.toString(khz) : String.format(Locale.US, khz % 100 == 0 ? "%.1f" : "%.2f", khz / 1000.0);
    }

    public static String unit(boolean am) { return am ? "kHz" : "MHz"; }

    /**
     * Fréquence, en kHz, d'un texte écrit par la radio : des MHz en FM (« 102.3 »), des kHz en AM (« 1206 ») ; -1 s'il n'en
     * contient pas. Les chiffres et la virgule de toutes les langues sont lus.
     */
    public static int khz(String s) {
        StringBuilder b = new StringBuilder();
        boolean point = false;
        for (int i = 0; s != null && i < s.length(); i++) {
            char c = s.charAt(i);
            int digit = Character.digit(c, 10);
            if (digit >= 0) b.append((char) ('0' + digit));
            else if (b.length() == 0) continue;
            else if (!point && (c == '.' || c == ',' || c == '\u066B')) { b.append('.'); point = true; }
            else break;
        }
        if (b.length() == 0 || b.length() > 9) return -1;
        double v = Double.parseDouble(b.toString());
        return (int) Math.round(v < 200 ? v * 1000 : v);
    }
}
