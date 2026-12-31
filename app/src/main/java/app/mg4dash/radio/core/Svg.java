package app.mg4dash.radio.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lecteur SVG minimal pour les logos de stations FM que la collection FM-DX n'a qu'en SVG (Europe 1, Europe 2…).
 * Radio Dash tourne en appli système (pas de vue web possible), et Android 9 n'a pas de lecteur SVG.
 *
 * Compris : svg (width, height, viewBox), g, path, rect, circle, ellipse, polygon, polyline ; fill (attribut ou style),
 * fill-opacity, opacity, fill-rule, transform (matrix, translate, scale, rotate). Les contours (stroke) sont ignorés.
 * Feuilles de style internes simples (<style> à règles de classe ou d'élément : « .st0{fill:#D3462D} », Rádio Comercial,
 * Portugal, MG4Dash #210) ; tout autre sélecteur ou une règle @ fait refuser le fichier.
 * Tout ce qui changerait l'image sans être compris (dégradés, texte, images, sélecteurs complexes, use, masques
 * appliqués) fait rendre null : pas de logo plutôt qu'un logo faux.
 *
 * Sans classe Android : les formes sortent en coordonnées finales (transformations déjà appliquées), dessinées par
 * FmLogo ; testé sur la JVM.
 */
public final class Svg {
    /** Une forme pleine : contour (suite de M, L, C, Z avec leurs points) et couleur ARGB. */
    public static final class Shape {
        final List<float[]> ops = new ArrayList<>();   // {type, x, y, …} : 0 M, 1 L, 2 C (3 points), 3 Z
        int color;
        boolean evenOdd;
    }

    final float width, height;
    final List<Shape> shapes = new ArrayList<>();

    private Svg(float w, float h) { width = w; height = h; }

    private static final Pattern TAG = Pattern.compile("<(/?)([A-Za-z][\\w:.-]*)((?:\\s+[\\w:.-]+\\s*=\\s*(?:\"[^\"]*\"|'[^']*'))*)\\s*(/?)>", Pattern.DOTALL);
    private static final Pattern ATTR = Pattern.compile("([\\w:.-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", Pattern.DOTALL);
    private static final Pattern NUM = Pattern.compile("[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?");
    private static final Pattern XML_COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern XML_PI = Pattern.compile("(?s)<\\?.*?\\?>");
    private static final Pattern XML_DOCTYPE = Pattern.compile("(?s)<!DOCTYPE.*?>");
    private static final Pattern CSS_COMMENT = Pattern.compile("(?s)/\\*.*?\\*/");

    static Svg parse(String xml) {
        try {
            return read(xml);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Svg read(String xml) {
        xml = XML_DOCTYPE.matcher(XML_PI.matcher(XML_COMMENT.matcher(xml).replaceAll("")).replaceAll("")).replaceAll("");
        // Feuilles de style internes : lues puis retirées du texte (null = règle non comprise)
        Map<String, Map<String, String>> rules = new HashMap<>();
        Matcher st = STYLE.matcher(xml);
        while (st.find()) if (!css(st.group(1), rules)) return null;
        xml = STYLE.matcher(xml).replaceAll("");
        Svg out = null;
        float[] base = {1, 0, 0, 1, 0, 0};
        List<float[]> matrices = new ArrayList<>();
        List<Map<String, String>> styles = new ArrayList<>();
        List<String> open = new ArrayList<>();
        int skip = 0;   // dans defs, clipPath, metadata… : rien n'est dessiné
        Matcher t = TAG.matcher(xml);
        while (t.find()) {
            String name = t.group(2);
            int colon = name.indexOf(':');
            String local = (colon >= 0 ? name.substring(colon + 1) : name);
            boolean foreign = colon >= 0 && !name.startsWith("svg:");
            boolean closing = !t.group(1).isEmpty(), selfClosing = !t.group(4).isEmpty();
            if (closing) {
                if (open.isEmpty()) continue;
                String was = open.remove(open.size() - 1);
                if (was.startsWith("#")) skip--;
                else { matrices.remove(matrices.size() - 1); styles.remove(styles.size() - 1); }
                continue;
            }
            Map<String, String> a = new HashMap<>();
            Matcher m = ATTR.matcher(t.group(3));
            while (m.find()) a.put(m.group(1), m.group(2) != null ? m.group(2) : m.group(3));
            boolean inert = foreign || local.equals("defs") || local.equals("clipPath") || local.equals("metadata")
                    || local.equals("title") || local.equals("desc") || local.equals("namedview");
            if (skip > 0 || inert) {
                if (!selfClosing) { open.add("#" + name); skip++; }
                continue;
            }
            if (local.equals("style") || local.equals("text") || local.equals("image") || local.equals("use")
                    || local.equals("linearGradient") || local.equals("radialGradient") || local.equals("pattern")
                    || local.equals("mask") || local.equals("filter") || local.equals("symbol") || local.equals("foreignObject"))
                return null;
            if (a.containsKey("mask") || a.containsKey("filter")) return null;
            Map<String, String> style = new HashMap<>(styles.isEmpty() ? new HashMap<String, String>() : styles.get(styles.size() - 1));
            style.remove("opacity");   // l'opacité d'un groupe se multiplie, elle ne s'hérite pas telle quelle
            float groupOpacity = styles.isEmpty() ? 1f : num(styles.get(styles.size() - 1).get("#opacity"), 1f);
            for (String k : new String[]{"fill", "fill-opacity", "fill-rule", "opacity"}) if (a.containsKey(k)) style.put(k, a.get(k).trim());
            // Ordre CSS : attributs < règles d'élément < règles de classe < style en ligne
            Map<String, String> byElement = rules.get(local);
            if (byElement != null) style.putAll(byElement);
            if (a.containsKey("class")) for (String cl : a.get("class").trim().split("\\s+")) {
                Map<String, String> byClass = rules.get("." + cl);
                if (byClass != null) style.putAll(byClass);
            }
            if (a.containsKey("style")) for (String decl : a.get("style").split(";")) {
                int c = decl.indexOf(':');
                if (c > 0) style.put(decl.substring(0, c).trim(), decl.substring(c + 1).trim());
            }
            style.put("#opacity", String.valueOf(groupOpacity * num(style.get("opacity"), 1f)));
            float[] parent = matrices.isEmpty() ? base : matrices.get(matrices.size() - 1);
            float[] mat = a.containsKey("transform") ? mul(parent, transform(a.get("transform"))) : parent;
            if (local.equals("svg") && out == null) {
                float w = num(a.get("width"), 0), h = num(a.get("height"), 0);
                float[] vb = a.containsKey("viewBox") ? numbers(a.get("viewBox")) : null;
                if (vb != null && vb.length == 4 && vb[2] > 0 && vb[3] > 0) {
                    out = new Svg(vb[2], vb[3]);
                    mat = mul(mat, new float[]{1, 0, 0, 1, -vb[0], -vb[1]});
                } else if (w > 0 && h > 0) out = new Svg(w, h);
                else return null;
            } else if (out == null) return null;
            else if (!local.equals("g") && !local.equals("svg") && !local.equals("a")) {
                Shape s = shape(local, a, mat);
                if (s == null && !known(local)) return null;
                if (s != null && paint(s, style)) out.shapes.add(s);
            }
            if (!selfClosing) { open.add(name); matrices.add(mat); styles.add(style); }
        }
        return out == null || out.shapes.isEmpty() ? null : out;
    }

    private static final Pattern STYLE = Pattern.compile("(?s)<(?:svg:)?style\\b[^>]*>(.*?)</(?:svg:)?style\\s*>|<(?:svg:)?style\\b[^>]*/>");
    private static final Pattern SIMPLE_SELECTOR = Pattern.compile("\\.?[A-Za-z_][\\w-]*");

    /**
     * Règles « .a, .b, path { fill:#f00; opacity:.5 } » ajoutées à rules (clé « .classe » ou nom d'élément) ; false
     * pour tout ce qui n'est pas aussi simple (règle @, #id, sélecteur composé, attribut…).
     */
    public static boolean css(String text, Map<String, Map<String, String>> rules) {
        if (text == null) return true;
        String t = CSS_COMMENT.matcher(text.replace("<![CDATA[", "").replace("]]>", "")).replaceAll("").trim();
        if (t.contains("@")) return false;
        int at = 0;
        while (at < t.length()) {
            int open = t.indexOf('{', at), close = open < 0 ? -1 : t.indexOf('}', open);
            if (open < 0) return t.substring(at).trim().isEmpty();
            if (close < 0) return false;
            Map<String, String> decls = new HashMap<>();
            for (String d : t.substring(open + 1, close).split(";")) {
                int c = d.indexOf(':');
                if (c > 0) decls.put(d.substring(0, c).trim().toLowerCase(java.util.Locale.ROOT), d.substring(c + 1).replace("!important", "").trim());
            }
            for (String sel : t.substring(at, open).split(",")) {
                sel = sel.trim();
                if (!SIMPLE_SELECTOR.matcher(sel).matches()) return false;
                Map<String, String> m = rules.get(sel);
                if (m == null) rules.put(sel, m = new HashMap<>());
                m.putAll(decls);
            }
            at = close + 1;
        }
        return true;
    }

    private static boolean known(String local) {
        return local.equals("path") || local.equals("rect") || local.equals("circle") || local.equals("ellipse")
                || local.equals("polygon") || local.equals("polyline") || local.equals("line");
    }

    /** Couleur de remplissage ; false si la forme n'est pas remplie (fill none). Null si la couleur n'est pas comprise. */
    private static boolean paint(Shape s, Map<String, String> style) {
        String fill = style.get("fill");
        if (fill == null) fill = "black";
        if (fill.equals("none") || fill.equals("transparent")) return false;
        Integer rgb = color(fill);
        if (rgb == null) throw new IllegalArgumentException("fill " + fill);
        float alpha = num(style.get("fill-opacity"), 1f) * num(style.get("#opacity"), 1f);
        s.color = (Math.round(Math.max(0f, Math.min(1f, alpha)) * 255) << 24) | (rgb & 0xFFFFFF);
        s.evenOdd = "evenodd".equals(style.get("fill-rule"));
        return (s.color >>> 24) != 0;
    }

    static Integer color(String c) {
        c = c.trim().toLowerCase(Locale.ROOT);
        if (c.matches("#[0-9a-f]{6}")) return Integer.parseInt(c.substring(1), 16);
        if (c.matches("#[0-9a-f]{3}")) {
            int r = Character.digit(c.charAt(1), 16), g = Character.digit(c.charAt(2), 16), b = Character.digit(c.charAt(3), 16);
            return (r * 17 << 16) | (g * 17 << 8) | b * 17;
        }
        if (c.startsWith("rgb(")) {
            float[] v = numbers(c);
            if (v.length < 3) return null;
            boolean pct = c.contains("%");
            int r = clamp(pct ? v[0] * 2.55f : v[0]), g = clamp(pct ? v[1] * 2.55f : v[1]), b = clamp(pct ? v[2] * 2.55f : v[2]);
            return (r << 16) | (g << 8) | b;
        }
        switch (c) {
            case "black": case "currentcolor": return 0x000000;
            case "white": return 0xFFFFFF;
            case "red": return 0xFF0000;
            case "blue": return 0x0000FF;
            case "yellow": return 0xFFFF00;
            case "green": return 0x008000;
            case "gray": case "grey": return 0x808080;
            case "orange": return 0xFFA500;
            default: return null;   // dégradé (url(#…)) ou nom inconnu
        }
    }

    private static int clamp(float v) { return Math.max(0, Math.min(255, Math.round(v))); }

    private static Shape shape(String local, Map<String, String> a, float[] m) {
        Shape s = new Shape();
        Pen p = new Pen(s, m);
        switch (local) {
            case "path":
                if (a.get("d") == null) return null;
                path(a.get("d"), p);
                break;
            case "rect": {
                float x = num(a.get("x"), 0), y = num(a.get("y"), 0), w = num(a.get("width"), 0), h = num(a.get("height"), 0);
                if (w <= 0 || h <= 0) return null;
                float rx = num(a.get("rx"), -1), ry = num(a.get("ry"), -1);
                if (rx < 0) rx = Math.max(ry, 0);
                if (ry < 0) ry = rx;
                rx = Math.min(rx, w / 2); ry = Math.min(ry, h / 2);
                if (rx <= 0 || ry <= 0) { p.move(x, y); p.line(x + w, y); p.line(x + w, y + h); p.line(x, y + h); p.close(); }
                else {
                    p.move(x + rx, y); p.line(x + w - rx, y); p.arc(rx, ry, 0, false, true, x + w, y + ry);
                    p.line(x + w, y + h - ry); p.arc(rx, ry, 0, false, true, x + w - rx, y + h);
                    p.line(x + rx, y + h); p.arc(rx, ry, 0, false, true, x, y + h - ry);
                    p.line(x, y + ry); p.arc(rx, ry, 0, false, true, x + rx, y); p.close();
                }
                break;
            }
            case "circle": case "ellipse": {
                float cx = num(a.get("cx"), 0), cy = num(a.get("cy"), 0);
                float rx = num(a.get(local.equals("circle") ? "r" : "rx"), 0), ry = num(a.get(local.equals("circle") ? "r" : "ry"), 0);
                if (rx <= 0 || ry <= 0) return null;
                p.move(cx + rx, cy); p.arc(rx, ry, 0, false, true, cx - rx, cy); p.arc(rx, ry, 0, false, true, cx + rx, cy); p.close();
                break;
            }
            case "polygon": case "polyline": {
                float[] v = a.get("points") == null ? new float[0] : numbers(a.get("points"));
                if (v.length < 6) return null;
                p.move(v[0], v[1]);
                for (int i = 2; i + 1 < v.length; i += 2) p.line(v[i], v[i + 1]);
                p.close();
                break;
            }
            default:
                return null;   // line : un trait, rien à remplir
        }
        return s.ops.isEmpty() ? null : s;
    }

    /** Trace dans le repère de la forme et écrit les points transformés. */
    private static final class Pen {
        final Shape s; final float[] m;
        float x, y, startX, startY;
        Pen(Shape s, float[] m) { this.s = s; this.m = m; }
        private float tx(float px, float py) { return m[0] * px + m[2] * py + m[4]; }
        private float ty(float px, float py) { return m[1] * px + m[3] * py + m[5]; }
        void move(float px, float py) { s.ops.add(new float[]{0, tx(px, py), ty(px, py)}); x = startX = px; y = startY = py; }
        void line(float px, float py) { s.ops.add(new float[]{1, tx(px, py), ty(px, py)}); x = px; y = py; }
        void cubic(float x1, float y1, float x2, float y2, float px, float py) {
            s.ops.add(new float[]{2, tx(x1, y1), ty(x1, y1), tx(x2, y2), ty(x2, y2), tx(px, py), ty(px, py)});
            x = px; y = py;
        }
        void quad(float x1, float y1, float px, float py) {
            cubic(x + 2f / 3f * (x1 - x), y + 2f / 3f * (y1 - y), px + 2f / 3f * (x1 - px), py + 2f / 3f * (y1 - py), px, py);
        }
        void close() { s.ops.add(new float[]{3}); x = startX; y = startY; }

        /** Arc elliptique SVG (notation aux extrémités) converti en courbes de Bézier. */
        void arc(float rx, float ry, float rotation, boolean large, boolean sweep, float px, float py) {
            if (rx == 0 || ry == 0 || (px == x && py == y)) { line(px, py); return; }
            rx = Math.abs(rx); ry = Math.abs(ry);
            double phi = Math.toRadians(rotation), cos = Math.cos(phi), sin = Math.sin(phi);
            double dx = (x - px) / 2.0, dy = (y - py) / 2.0;
            double x1 = cos * dx + sin * dy, y1 = -sin * dx + cos * dy;
            double lambda = x1 * x1 / (rx * rx) + y1 * y1 / (ry * ry);
            double rX = rx, rY = ry;
            if (lambda > 1) { rX *= Math.sqrt(lambda); rY *= Math.sqrt(lambda); }
            double num = rX * rX * rY * rY - rX * rX * y1 * y1 - rY * rY * x1 * x1;
            double den = rX * rX * y1 * y1 + rY * rY * x1 * x1;
            double k = (large == sweep ? -1 : 1) * Math.sqrt(Math.max(0, num / den));
            double cxp = k * rX * y1 / rY, cyp = -k * rY * x1 / rX;
            double cx = cos * cxp - sin * cyp + (x + px) / 2.0, cy = sin * cxp + cos * cyp + (y + py) / 2.0;
            double a1 = Math.atan2((y1 - cyp) / rY, (x1 - cxp) / rX);
            double a2 = Math.atan2((-y1 - cyp) / rY, (-x1 - cxp) / rX);
            double da = a2 - a1;
            if (sweep && da < 0) da += 2 * Math.PI;
            if (!sweep && da > 0) da -= 2 * Math.PI;
            int n = (int) Math.ceil(Math.abs(da) / (Math.PI / 2) - 1e-9);
            double step = da / n, tan = 4.0 / 3.0 * Math.tan(step / 4);
            double ang = a1;
            for (int i = 0; i < n; i++) {
                double c1 = Math.cos(ang), s1 = Math.sin(ang), c2 = Math.cos(ang + step), s2 = Math.sin(ang + step);
                double ex1 = rX * (c1 - tan * s1), ey1 = rY * (s1 + tan * c1);
                double ex2 = rX * (c2 + tan * s2), ey2 = rY * (s2 - tan * c2);
                double ex = rX * c2, ey = rY * s2;
                float endX = i == n - 1 ? px : (float) (cos * ex - sin * ey + cx);
                float endY = i == n - 1 ? py : (float) (sin * ex + cos * ey + cy);
                cubic((float) (cos * ex1 - sin * ey1 + cx), (float) (sin * ex1 + cos * ey1 + cy),
                        (float) (cos * ex2 - sin * ey2 + cx), (float) (sin * ex2 + cos * ey2 + cy), endX, endY);
                ang += step;
            }
        }
    }

    private static final Pattern PATH_TOKEN = Pattern.compile("([MmLlHhVvCcSsQqTtAaZz])|(" + NUM.pattern() + ")");

    private static void path(String d, Pen p) {
        Matcher t = PATH_TOKEN.matcher(d);
        List<Object> tokens = new ArrayList<>();
        while (t.find()) tokens.add(t.group(1) != null ? (Object) t.group(1).charAt(0) : (Object) Float.valueOf(t.group(2)));
        // Drapeaux d'arc collés (« a1 1 0 01 2 3 ») : rares dans les logos, non gérés → la forme est refusée par le manque d'arguments
        int i = 0;
        char cmd = 0;
        float lastCx = 0, lastCy = 0;   // dernier point de contrôle (pour S et T)
        char prev = 0;
        while (i < tokens.size()) {
            if (tokens.get(i) instanceof Character) cmd = (Character) tokens.get(i++);
            else if (cmd == 0) throw new IllegalArgumentException("path");
            else if (cmd == 'M') cmd = 'L';
            else if (cmd == 'm') cmd = 'l';
            boolean rel = Character.isLowerCase(cmd);
            float ox = rel ? p.x : 0, oy = rel ? p.y : 0;
            switch (Character.toUpperCase(cmd)) {
                case 'Z': p.close(); break;
                case 'M': { float[] v = take(tokens, i, 2); i += 2; p.move(ox + v[0], oy + v[1]); break; }
                case 'L': { float[] v = take(tokens, i, 2); i += 2; p.line(ox + v[0], oy + v[1]); break; }
                case 'H': { float[] v = take(tokens, i, 1); i += 1; p.line(ox + v[0], p.y); break; }
                case 'V': { float[] v = take(tokens, i, 1); i += 1; p.line(p.x, oy + v[0]); break; }
                case 'C': {
                    float[] v = take(tokens, i, 6); i += 6;
                    lastCx = ox + v[2]; lastCy = oy + v[3];
                    p.cubic(ox + v[0], oy + v[1], lastCx, lastCy, ox + v[4], oy + v[5]);
                    break;
                }
                case 'S': {
                    float[] v = take(tokens, i, 4); i += 4;
                    boolean smooth = prev == 'C' || prev == 'S';
                    float x1 = smooth ? 2 * p.x - lastCx : p.x, y1 = smooth ? 2 * p.y - lastCy : p.y;
                    lastCx = ox + v[0]; lastCy = oy + v[1];
                    p.cubic(x1, y1, lastCx, lastCy, ox + v[2], oy + v[3]);
                    break;
                }
                case 'Q': {
                    float[] v = take(tokens, i, 4); i += 4;
                    lastCx = ox + v[0]; lastCy = oy + v[1];
                    p.quad(lastCx, lastCy, ox + v[2], oy + v[3]);
                    break;
                }
                case 'T': {
                    float[] v = take(tokens, i, 2); i += 2;
                    boolean smooth = prev == 'Q' || prev == 'T';
                    lastCx = smooth ? 2 * p.x - lastCx : p.x; lastCy = smooth ? 2 * p.y - lastCy : p.y;
                    p.quad(lastCx, lastCy, ox + v[0], oy + v[1]);
                    break;
                }
                case 'A': {
                    float[] v = take(tokens, i, 7); i += 7;
                    p.arc(v[0], v[1], v[2], v[3] != 0, v[4] != 0, ox + v[5], oy + v[6]);
                    break;
                }
                default: throw new IllegalArgumentException("path " + cmd);
            }
            prev = Character.toUpperCase(cmd);
        }
    }

    private static float[] take(List<Object> tokens, int at, int n) {
        float[] v = new float[n];
        for (int k = 0; k < n; k++) {
            if (at + k >= tokens.size() || !(tokens.get(at + k) instanceof Float)) throw new IllegalArgumentException("path args");
            v[k] = (Float) tokens.get(at + k);
        }
        return v;
    }

    private static final Pattern TRANSFORM = Pattern.compile("(matrix|translate|scale|rotate|skewX|skewY)\\s*\\(([^)]*)\\)");

    static float[] transform(String t) {
        float[] m = {1, 0, 0, 1, 0, 0};
        Matcher f = TRANSFORM.matcher(t);
        while (f.find()) {
            float[] v = numbers(f.group(2));
            float[] n;
            switch (f.group(1)) {
                case "matrix": if (v.length != 6) throw new IllegalArgumentException("matrix"); n = v; break;
                case "translate": n = new float[]{1, 0, 0, 1, v[0], v.length > 1 ? v[1] : 0}; break;
                case "scale": n = new float[]{v[0], 0, 0, v.length > 1 ? v[1] : v[0], 0, 0}; break;
                case "rotate": {
                    double r = Math.toRadians(v[0]);
                    float c = (float) Math.cos(r), s = (float) Math.sin(r);
                    n = new float[]{c, s, -s, c, 0, 0};
                    if (v.length >= 3) n = mul(mul(new float[]{1, 0, 0, 1, v[1], v[2]}, n), new float[]{1, 0, 0, 1, -v[1], -v[2]});
                    break;
                }
                default: throw new IllegalArgumentException("transform " + f.group(1));
            }
            m = mul(m, n);
        }
        return m;
    }

    /** a puis b appliqué d'abord aux points : résultat = a × b. */
    static float[] mul(float[] a, float[] b) {
        return new float[]{a[0] * b[0] + a[2] * b[1], a[1] * b[0] + a[3] * b[1], a[0] * b[2] + a[2] * b[3], a[1] * b[2] + a[3] * b[3],
                a[0] * b[4] + a[2] * b[5] + a[4], a[1] * b[4] + a[3] * b[5] + a[5]};
    }

    private static float[] numbers(String s) {
        Matcher n = NUM.matcher(s);
        List<Float> l = new ArrayList<>();
        while (n.find()) l.add(Float.valueOf(n.group()));
        float[] v = new float[l.size()];
        for (int i = 0; i < v.length; i++) v[i] = l.get(i);
        return v;
    }

    private static float num(String s, float def) {
        if (s == null) return def;
        Matcher n = NUM.matcher(s);
        return n.find() ? Float.parseFloat(n.group()) : def;
    }
}
