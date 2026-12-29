package app.mg4dash.radio.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Station DAB+ qui porte le nom d'une ville : c'est celle de son réseau (demande du propriétaire, 22/12/2026), « NRJ PARIS » est
 * NRJ. Le code n'est pas le même : seul le début du nom les relie.
 *
 * Pour le logo, il suffit que le début du nom soit celui d'une station connue (prefixes). Pour écouter une station à la place
 * d'une autre (favori dans une autre ville, bascule vers la FM), il faut plus : la fin du nom doit être celle d'une ville, et
 * c'en est une si le nom du multiplex la porte aussi (« NRJ PARIS » sur « PARIS 6A »).
 */
public final class LocalName {
    /** Radios locales du service public : le même nom partout, mais chacune son programme. L'une ne remplace jamais l'autre. */
    private static final Set<String> OWN_PROGRAMME = new HashSet<>(Arrays.asList(
            "ICI", "FRANCEBLEU", "BBC", "BBCRADIO", "ABC", "ABCRADIO"));

    /** Mots courants : seuls, ils ne nomment aucune station (« ANTENNE BAYERN » et « ANTENNE THÜRINGEN » n'ont rien en commun). */
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(
            "RADIO", "RADIOS", "FRANCE", "ANTENNE", "STUDIO", "STATION", "HIT", "HITS", "HITRADIO", "MUSIC", "MUSIQUE", "CLASSIC",
            "JAZZ", "ROCK", "GOLD", "DANCE", "INFO", "NEWS", "SPORT", "LOCAL", "DIGITAL", "RADIOSWISS"));

    private LocalName() {}

    public static boolean common(String brand) { return COMMON.contains(brand); }

    /** Marque du réseau d'une station qui porte le nom de sa ville (« NRJ ») ; vide si son nom n'en porte pas. */
    public static String network(String name, String multiplex) {
        List<String> words = FmLogoBrands.words(name), label = FmLogoBrands.words(multiplex);
        int n = words.size();
        while (n > 1 && letters(words.get(n - 1)) && label.contains(words.get(n - 1))) n--;
        String brand = n == words.size() ? "" : FmLogoBrands.brandOf(words.subList(0, n));
        return common(brand) ? "" : brand;
    }

    /**
     * Ce qui est commun à une station et à ses versions d'autres villes : « NRJ » pour « NRJ PARIS », « NRJ LYON » et « NRJ ».
     * Vide si aucune autre ne peut la remplacer.
     */
    public static String core(String name, String multiplex) {
        String network = network(name, multiplex), core = network.isEmpty() ? FmLogoBrands.brand(name) : network;
        return OWN_PROGRAMME.contains(core) ? "" : core;
    }

    /**
     * Débuts possibles du nom, du plus long au plus court, pour y reconnaître une station plus connue : « NRJ COTE D'AZUR »
     * donne « NRJ COTE D », « NRJ COTE » et « NRJ ». Jamais au prix d'un chiffre : « EUROPE 1 » n'est pas une version d'« EUROPE ».
     */
    public static List<String> prefixes(String name) {
        List<String> words = FmLogoBrands.words(name), out = new ArrayList<>();
        for (int n = words.size() - 1; n > 0 && letters(words.get(n)); n--) {
            String brand = FmLogoBrands.brandOf(words.subList(0, n));
            if (!brand.isEmpty() && !common(brand)) out.add(brand);
        }
        return out;
    }

    private static boolean letters(String word) {
        for (int i = 0; i < word.length(); i++) if (word.charAt(i) < 'A') return false;
        return true;
    }
}
