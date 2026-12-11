package com.techgenius.tvoslauncher;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which channel of the viewer's subscription carries each match (the rules alone, no network; ported from OUSWIS
 * Glass TV's Carriers.kt and LiveTv.kt). A table, editable in Settings, names each competition's broadcaster only; the
 * match's own channel comes from the broadcaster's channels' programme guides in the subscription: the one whose guide
 * names both teams around the kickoff. Sections' names, channels showing another match or another sport, films and on
 * demand, platforms' names and dead streams are left; two matches at the same time never share a channel.
 */
final class MatchCarriers {
    private MatchCarriers() {}

    // ---------------------------------------------------------------- the table

    /** The six broadcasters (network keys) and their names as shown on the cards. */
    static final String[] IDS = {"thmanyah", "bein", "starzplay", "stctv", "mbcaction", "shahid"};
    static final Map<String, String> NAME = new LinkedHashMap<>();
    static {
        NAME.put("thmanyah", "ثمانية"); NAME.put("bein", "بي إن سبورت"); NAME.put("starzplay", "ستارز بلاي");
        NAME.put("stctv", "إس تي سي"); NAME.put("mbcaction", "إم بي سي أكشن"); NAME.put("shahid", "شاهد");
    }

    static final class Row {
        final String id, label; final Pattern pattern; final List<String> defaults;
        Row(String id, String label, String pattern, String... defaults) { this.id = id; this.label = label; this.pattern = Pattern.compile(pattern); this.defaults = Arrays.asList(defaults); }
    }

    /** The first row that matches decides (the cups first: «كأس العالم» is no league). */
    static final Row[] ROWS = {
        new Row("cups", "أبطال أوروبا وآسيا للنخبة وآسيا ٢ وكأس العالم",
            "أبطال أوروبا|أبطال آسيا|(?<!تصفيات )كأس العالم(?! للأندية)|(?i)champions league|uefa\\.champions|afc\\.champions|afc\\.cup|afc champions|(?<!club )world cup(?! qual)|fifa\\.world(?!q)", "bein"),
        new Row("saudi", "دوري روشن وكأس الملك والسوبر السعودي",
            "روشن|الدوري السعودي|دوري روشن السعودي|كأس الملك|خادم الحرمين|السوبر السعودي|(?i)ksa\\.|roshn|saudi pro|saudi super|king'?s cup", "thmanyah"),
        new Row("eng_esp_fra", "الإنجليزي والإسباني والفرنسي",
            "الإنجليزي|الإنجليزية|الإسباني|إسبانيا|الفرنسي|فرنسا|(?i)eng\\.|esp\\.|fra\\.|premier league|fa cup|la ?liga|copa del rey|ligue 1|coupe de france", "bein"),
        new Row("europa", "الدوري الأوروبي",
            "الدوري الأوروبي|الدوري الاوروبي|الدوري الأوربي|الدوري الاوربي|المؤتمر الأوروبي|(?i)uefa\\.europa|europa|conference league", "bein"),
        new Row("italy", "الإيطالي", "الإيطالي|الايطالي|إيطاليا|ايطاليا|(?i)ita\\.|serie a|coppa italia|supercoppa", "stctv", "starzplay"),
        new Row("germany", "الألماني", "الألماني|ألمانيا|(?i)ger\\.|bundesliga|dfb", "mbcaction", "shahid"),
    };

    /** The viewer's changes from Settings (row id → broadcasters; an empty list is «no broadcaster»). */
    static volatile Map<String, List<String>> overrides = Collections.emptyMap();

    static List<String> broadcasters(Row row) { List<String> o = overrides.get(row.id); return o != null ? o : row.defaults; }

    /** The Saudi national team's matches are not in the table. */
    static Row row(String competition) {
        if (competition == null || competition.contains("المنتخب") || competition.contains("saudi-national")) return null;
        for (Row r : ROWS) if (r.pattern.matcher(competition).find()) return r;
        return null;
    }

    static List<String> forCompetition(String competition) { Row r = row(competition); return r == null ? Collections.<String>emptyList() : broadcasters(r); }

    static String name(String id) { String n = NAME.get(id); return n == null ? id : n; }

    static String names(List<String> ids) { StringBuilder b = new StringBuilder(); for (String id : ids) { if (b.length() > 0) b.append(" / "); b.append(name(id)); } return b.toString(); }

    /** Saved as «stctv,starzplay» (empty: no broadcaster); unknown ids are dropped. */
    static List<String> parse(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String p : s.split(",")) { String id = p.trim().toLowerCase(Locale.ROOT); if (NAME.containsKey(id) && !out.contains(id)) out.add(id); }
        return out;
    }

    static String save(List<String> ids) { StringBuilder b = new StringBuilder(); for (String id : ids) { if (b.length() > 0) b.append(','); b.append(id); } return b.toString(); }

    // ---------------------------------------------------------------- the subscription's channels

    static final class Ch {
        final String id, name, category;
        Ch(String id, String name, String category) { this.id = id; this.name = name; this.category = category == null ? "" : category; }
        @Override public String toString() { return id + ":" + name; }
    }

    static final class Prog {
        final String title; final long start, end;
        Prog(String title, long start, long end) { this.title = title; this.start = start; this.end = end; }
    }

    static final class Match {
        final String key, competition, homeEn, homeAr, awayEn, awayAr, state; final long kickoff;
        Match(String key, String competition, long kickoff, String state, String homeEn, String homeAr, String awayEn, String awayAr) {
            this.key = key; this.competition = competition; this.kickoff = kickoff; this.state = state == null ? "pre" : state;
            this.homeEn = homeEn; this.homeAr = homeAr; this.awayEn = awayEn; this.awayAr = awayAr;
        }
    }

    /** Superscript and small-capital letters as plain ones («ᴴᴰ» is HD, «ʰᵉᵛᶜ» HEVC): panels decorate names so. */
    static String plain(String name) {
        if (name == null) return "";
        boolean ascii = true;
        for (int i = 0; i < name.length() && ascii; i++) if (name.charAt(i) >= 0x80) ascii = false;
        if (ascii) return name;                                    // (most names: nothing to change, no work)
        String n = Normalizer.normalize(name, Normalizer.Form.NFKC);
        StringBuilder b = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c == '⚽') b.append('o');                       // «beIN Sp⚽rts»
            else if (c >= 0x1D00 && c <= 0x1D2B) b.append(smallCapital(c));
            else b.append(c);
        }
        return b.toString();
    }

    private static char smallCapital(char c) {
        switch (c) { case 'ᴀ': return 'a'; case 'ʙ': return 'b'; case 'ᴄ': return 'c'; case 'ᴅ': return 'd'; case 'ᴇ': return 'e'; case 'ɢ': return 'g'; case 'ʜ': return 'h';
            case 'ɪ': return 'i'; case 'ᴊ': return 'j'; case 'ᴋ': return 'k'; case 'ʟ': return 'l'; case 'ᴍ': return 'm'; case 'ɴ': return 'n'; case 'ᴏ': return 'o'; case 'ᴘ': return 'p';
            case 'ʀ': return 'r'; case 'ᴛ': return 't'; case 'ᴜ': return 'u'; case 'ᴠ': return 'v'; case 'ᴡ': return 'w'; case 'ʏ': return 'y'; case 'ᴢ': return 'z'; default: return c; }
    }

    private static final Pattern NOT_SPORT = Pattern.compile("\\b(od|vod|on ?demand|films?|movies?|cinema|drama|series|box ?office|kids|junior)\\b|افلام|مسلسلات|دراما|سينما");
    private static final String[] NUMBER_WORDS = {"one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten"};
    private static final Pattern NUMBER_WORD = Pattern.compile("\\b(one|two|three|four|five|six|seven|eight|nine|ten)\\b");
    private static final String[][] FAMILIES = {
        {"thmanyah", "thmanyah|thamanyah|thmanyh|thmanya|thamanya|thamaniya|thmaniya|ثمانيه"},
        {"ssc", "\\bssc\\b|اس اس سي|اس\\.? ?اس\\.? ?سي"},
        {"bein", "be ?in|بي ?ان"},
        {"adsports", "abu ?dhabi ?sports?|\\bad ?sports?|ابوظبي الرياضيه|ابو ظبي الرياضيه"},
        {"alkass", "al ?kass|الكاس"},
        {"dubaisports", "dubai ?sports?|دبي الرياضيه"},
        {"shahid", "shahid|شاهد"},
        {"mbcaction", "mbc ?action|ام ?بي ?سي ?اكشن"},
        {"starzplay", "starz ?play|ستارز ?بلاي|ستارزبلاي"},
        {"stctv", "\\bstc ?tv\\b|\\bstc ?sports?\\b|\\bstc ?(?=\\d)|اس ?تي ?سي"},
    };
    private static final Pattern[] FAMILY_PATTERNS = new Pattern[FAMILIES.length];
    static { for (int i = 0; i < FAMILIES.length; i++) FAMILY_PATTERNS[i] = Pattern.compile(FAMILIES[i][1]); }
    private static final String[][] EXTRAS = {{"extra", "\\bx?tra\\b|\\bextra\\b|اكسترا"}, {"max", "\\bmax\\b|ماكس"}, {"premium", "premium|بريميوم"},
        {"news", "\\bnews\\b|اخباري"}, {"plus", "\\bplus\\b|بلس"}};
    private static final Pattern[] EXTRA_PATTERNS = new Pattern[EXTRAS.length];
    static { for (int i = 0; i < EXTRAS.length; i++) EXTRA_PATTERNS[i] = Pattern.compile(EXTRAS[i][1]); }
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern HARAKAT = Pattern.compile("[\\u064b-\\u065f\\u0640]");

    /** Lower case, plain letters, one alef, «ة» as «ه», Arabic and Persian digits as Latin ones. */
    static String normalized(String name) {
        String n = plain(name).toLowerCase(Locale.ROOT);
        n = HARAKAT.matcher(n).replaceAll("").replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي');
        StringBuilder b = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c >= '٠' && c <= '٩') b.append((char) ('0' + (c - '٠')));
            else if (c >= '۰' && c <= '۹') b.append((char) ('0' + (c - '۰')));
            else b.append(c);
        }
        return b.toString();
    }

    /** aliasKey is asked for the same names again and again: each name is worked out once (a few thousand kept). */
    private static final Map<String, String> ALIAS = new java.util.concurrent.ConcurrentHashMap<>();

    /** «THMANYAH 1 HD», «SA| Thmanyah Sports 1» and «ثمانية ١» are all «thmanyah1»; "" for a channel of no known network or a film one. */
    static String aliasKey(String name) {
        if (name == null) return "";
        String known = ALIAS.get(name);
        if (known != null) return known;
        String k = aliasKeyOf(name);
        if (ALIAS.size() > 20000) ALIAS.clear();
        ALIAS.put(name, k);
        return k;
    }

    private static String aliasKeyOf(String name) {
        String n = normalized(name);
        Matcher w = NUMBER_WORD.matcher(n); StringBuffer sb = new StringBuffer();
        while (w.find()) w.appendReplacement(sb, String.valueOf(Arrays.asList(NUMBER_WORDS).indexOf(w.group(1)) + 1));
        w.appendTail(sb); n = sb.toString();
        if (NOT_SPORT.matcher(n).find()) return "";                 // films, series, on demand: never a match's channel («BEIN OD FILMS»)
        String family = null;
        for (int i = 0; i < FAMILIES.length; i++) if (FAMILY_PATTERNS[i].matcher(n).find()) { family = FAMILIES[i][0]; break; }
        if (family == null) return "";
        StringBuilder extras = new StringBuilder();
        for (int i = 0; i < EXTRAS.length; i++) if (EXTRA_PATTERNS[i].matcher(n).find()) extras.append(EXTRAS[i][0]);
        String number = "";
        Matcher d = DIGITS.matcher(n);
        while (d.find()) if (d.group().length() <= 2) { number = d.group().replaceFirst("^0+", ""); break; } // («1080p» or a year is no number)
        return family + extras + number;
    }

    static String family(String name) { return trimDigits(aliasKey(name)); }

    static String trimDigits(String s) { int e = s.length(); while (e > 0 && Character.isDigit(s.charAt(e - 1))) e--; return s.substring(0, e); }

    private static final Pattern PREFIX = Pattern.compile("^\\s*(?:[A-Za-z]{2,3}|\\d{1,2}[Kk])\\s*[|:]\\s*");
    private static final Pattern QUALITY_TAGS = Pattern.compile("(?i)[\\[(]?\\b(?:h\\.?265|hevc|x265|4k|uhd|fhd|hd|sd|raw|lq|1080p?|720p?)\\b[\\])]?");
    private static final Pattern BAD_QUALITY = Pattern.compile("(?i)(4k|uhd|2160|h\\.?265|hevc|x265|\\b(?:raw|lq)\\b)");
    private static final Pattern GOOD_QUALITY = Pattern.compile("(?i)\\b(fhd|hd|1080p?|720p?)\\b");
    private static final Pattern SD = Pattern.compile("(?i)\\bsd\\b");
    private static final Pattern FOREIGN = Pattern.compile("^\\s*(?!AR\\b)[A-Za-z]{2,3}\\s*[|:]");
    private static final Pattern FHD = Pattern.compile("(?i)\\b(fhd|1080p?)\\b");
    private static final Pattern HD_ONLY = Pattern.compile("(?i)\\bhd\\b");
    private static final Pattern SPO_STC = Pattern.compile("(?i)^\\s*spo\\s*[|:]\\s*stc\\b");
    private static final Pattern SEPARATOR = Pattern.compile("([#=\\-_*~+])\\1{2,}");
    private static final Pattern EVENT = Pattern.compile("(?i)\\bppv\\b|\\bpay ?per ?view\\b|\\bevents?\\b|\\bminasa\\b|منصة|الحدث");
    private static final Pattern PLATFORM = Pattern.compile("(?i)\\bconnect\\b|\\bapp\\b|\\btod\\b|تطبيق|منصة");

    /** One channel however many copies: «FR| beIN SPORTS 1 HD (H.265)» and «beIN SPORTS 1» are both «bein sports 1». */
    static String key(String name) {
        return QUALITY_TAGS.matcher(PREFIX.matcher(name).replaceFirst("")).replaceAll(" ").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /** A channel's clean name: without «FR|» and quality tags. */
    static String shown(String raw) {
        String name = plain(raw);
        String s = QUALITY_TAGS.matcher(PREFIX.matcher(name).replaceFirst("")).replaceAll("").replaceAll("[()\\[\\]]", "").replaceAll("\\s+", " ").trim();
        return s.isEmpty() ? name : s;
    }

    static int quality(String name) {
        if (BAD_QUALITY.matcher(name).find()) return 3;
        if (GOOD_QUALITY.matcher(name).find()) return 0;
        if (SD.matcher(name).find()) return 2;
        return 1;
    }

    /** A section's heading among the channels: a run of one mark («#####», «====»). */
    static boolean separator(String name) { return SEPARATOR.matcher(name).find(); }

    /** A pay-per-view or one-event channel: only when its own guide names the match. */
    static boolean eventChannel(String name) { return EVENT.matcher(plain(name)).find(); }

    /** A platform, not a channel («beIN SPORTS CONNECT», «Starz Play App»). */
    static boolean platformName(String name) { return PLATFORM.matcher(plain(name)).find(); }

    // ---------------------------------------------------------------- Arabic copies only

    /** Other countries' copies («FR| beIN SPORTS 1», a section «TURKEY SPORTS»): never opened. Codes in capitals only («beIN» is no «IN»). */
    private static final String[][] COUNTRIES = {
        {"فرنسية", "\\b(?:FR|FRA)\\b|(?i:france|french|francais|français)|فرنسا|فرنسي"},
        {"تركية", "\\b(?:TR|TUR)\\b|(?i:turkey|turkiye|türkiye|turkish)|تركيا|تركي"},
        {"بريطانية", "\\b(?:UK|GB)\\b|(?i:\\bengland\\b|british|united kingdom)|بريطاني"},
        {"إنجليزية", "\\bEN\\b|(?i:\\benglish\\b)"},
        {"أمريكية", "\\b(?:US|USA)\\b|(?i:\\bamerica)|امريكي|أمريكي"},
        {"إسبانية", "\\b(?:ES|ESP)\\b|(?i:\\bspain\\b|spanish|espa[nñ]a)|إسبانيا|اسبانيا"},
        {"إيطالية", "\\b(?:IT|ITA)\\b|(?i:\\bitaly\\b|\\bitalia\\b|italian)|إيطاليا|ايطاليا"},
        {"ألمانية", "\\b(?:DE|GER)\\b|(?i:germany|deutsch)|ألمانيا|المانيا"},
        {"برتغالية", "\\b(?:PT|POR)\\b|(?i:portugal)|البرتغال"},
        {"هولندية", "\\bNL\\b|(?i:netherlands|holland)"},
        {"بلجيكية", "\\bBE\\b(?=\\s*[|:])|(?i:belgium)"},
        {"سويسرية", "\\bCH\\b(?=\\s*[|:])|(?i:switzerland)"},
        {"كندية", "\\bCA\\b(?=\\s*[|:])|(?i:canada)"},
        {"أسترالية", "\\bAU\\b(?=\\s*[|:])|(?i:australia)"},
        {"إندونيسية", "\\bID\\b(?=\\s*[|:])|(?i:indonesia)"},
        {"ماليزية", "\\bMY\\b(?=\\s*[|:])|(?i:malaysia)"},
        {"هندية", "(?i:\\bindia\\b)"},
    };
    private static final Pattern[] COUNTRY_PATTERNS = new Pattern[COUNTRIES.length];
    static { for (int i = 0; i < COUNTRIES.length; i++) COUNTRY_PATTERNS[i] = Pattern.compile(COUNTRIES[i][1]); }
    private static final Pattern ARABIC_MARK = Pattern.compile("(?i:\\b(?:ar|ara|arb|ksa|sa|sau|mena|gulf)\\b|arabic|arabia|saudi|khaleej)|عرب|سعود|خليج");

    /** The other country a name says («فرنسية»), or null. */
    static String country(String name) {
        String n = plain(name);
        for (int i = 0; i < COUNTRIES.length; i++) if (COUNTRY_PATTERNS[i].matcher(n).find()) return COUNTRIES[i][0];
        return null;
    }

    /** The name says Arabic: «AR», «ARABIC», «MENA», Saudi, the Gulf. */
    static boolean arabicMark(String name) { return ARABIC_MARK.matcher(plain(name)).find(); }

    /** «AR|» (or «AR:») at the start: Arabic, the strongest mark of all. */
    private static final Pattern AR_PREFIX = Pattern.compile("^[^\\p{L}\\p{N}]*(?i:ar)\\s*[|:]");
    /** Another country's code at the start («FR|», «TR:», «UK|»). */
    private static final Pattern FOREIGN_PREFIX = Pattern.compile("^[^\\p{L}\\p{N}]*(FR|FRA|TR|TUR|UK|GB|US|USA|EN|ES|ESP|IT|ITA|DE|GER|PT|POR|NL|BE|CH|CA|AU|ID|MY|IN|PL|GR|RO|RU|SE|NO|DK|FI|AL|AT|BR|MX|LAT|EXYU|YU|IR|PK|AF|KU|KUR)\\s*[|:]", Pattern.CASE_INSENSITIVE);
    private static final String[][] PREFIX_COUNTRY = {{"FR", "فرنسية"}, {"FRA", "فرنسية"}, {"TR", "تركية"}, {"TUR", "تركية"}, {"UK", "بريطانية"}, {"GB", "بريطانية"},
        {"US", "أمريكية"}, {"USA", "أمريكية"}, {"EN", "إنجليزية"}, {"ES", "إسبانية"}, {"ESP", "إسبانية"}, {"IT", "إيطالية"}, {"ITA", "إيطالية"}, {"DE", "ألمانية"},
        {"GER", "ألمانية"}, {"PT", "برتغالية"}, {"POR", "برتغالية"}, {"NL", "هولندية"}, {"BE", "بلجيكية"}, {"CH", "سويسرية"}, {"CA", "كندية"}, {"AU", "أسترالية"},
        {"ID", "إندونيسية"}, {"MY", "ماليزية"}, {"IN", "هندية"}, {"PL", "بولندية"}, {"GR", "يونانية"}, {"RO", "رومانية"}, {"RU", "روسية"}, {"SE", "سويدية"},
        {"NO", "نرويجية"}, {"DK", "دنماركية"}, {"FI", "فنلندية"}, {"AL", "ألبانية"}, {"AT", "نمساوية"}, {"BR", "برازيلية"}, {"MX", "مكسيكية"}, {"LAT", "لاتينية"},
        {"EXYU", "يوغسلافية"}, {"YU", "يوغسلافية"}, {"IR", "إيرانية"}, {"PK", "باكستانية"}, {"AF", "أفغانية"}, {"KU", "كردية"}, {"KUR", "كردية"}};

    static boolean arPrefix(String name) { return AR_PREFIX.matcher(plain(name)).find(); }

    /** The other country a name starts with («FR|» → «فرنسية»), or null. */
    static String foreignPrefix(String name) {
        Matcher m = FOREIGN_PREFIX.matcher(plain(name));
        if (!m.find()) return null;
        String code = m.group(1).toUpperCase(Locale.ROOT);
        for (String[] p : PREFIX_COUNTRY) if (p[0].equals(code)) return p[1];
        return "أجنبية (" + code + ")";
    }

    /**
     * Why a copy is never opened («فرنسية»), or null. «AR|» at the start of its name wins over everything; then another
     * country in its name; then its section: «AR|» at its start, another country's code at its start (refused), an
     * Arabic word, another country's name.
     */
    static String rejected(Ch c) {
        if (arPrefix(c.name)) return null;
        String byName = foreignPrefix(c.name);
        if (byName == null) byName = country(c.name);
        if (byName != null) return byName;
        if (arPrefix(c.category)) return null;
        String bySection = foreignPrefix(c.category);
        if (bySection != null) return bySection;
        if (arabicMark(c.name) || arabicMark(c.category)) return null;
        return country(c.category);
    }

    /** Without other countries' copies. */
    static List<Ch> allowed(List<Ch> all) { List<Ch> out = new ArrayList<>(); for (Ch c : all) if (rejected(c) == null) out.add(c); return out; }

    /** A section of another country, never read: its name starts with another country's code, or names one and says nothing Arabic. */
    static String foreignSection(String section) {
        if (arPrefix(section)) return null;
        String p = foreignPrefix(section);
        if (p != null) return p;
        return arabicMark(section) ? null : country(section);
    }

    /** 0 «AR|» at the start of its name or its section's, 1 another Arabic mark, 2 one that says no country. */
    static int arabicRank(Ch c) { return arPrefix(c.name) || arPrefix(c.category) ? 0 : arabicMark(c.name) || arabicMark(c.category) ? 1 : 2; }

    /** The order to read a broadcaster's sections in: 0 «AR|», 1 another Arabic mark, 2 the rest. */
    static int sectionRank(String section) { return arPrefix(section) ? 0 : arabicMark(section) ? 1 : 2; }

    /** Which copy first: STC's own sections, then STC's short names, then quality (HD, FHD, unmarked, SD; 4K/H.265/RAW last), Arabic before foreign. */
    static long copyOrder(Ch c) {
        long section = plain(c.category).toLowerCase(Locale.ROOT).contains("stc exclusive") ? 0L : SPO_STC.matcher(plain(c.name)).find() ? 1_000_000_000L : 2_000_000_000L;
        String name = plain(c.name);
        String body = PREFIX.matcher(name).replaceFirst("");
        boolean foreign = FOREIGN.matcher(name).find() && !name.trim().toUpperCase(Locale.ROOT).startsWith("UHD");
        return arabicRank(c) * 10_000_000_000L + section + quality(body) * 100_000_000L + (foreign ? 10_000_000L : 0L) + (FHD.matcher(name).find() && !HD_ONLY.matcher(name).find() ? 500_000L : 0L) + (name.hashCode() & 511);
    }

    private static List<Ch> sortedCopies(List<Ch> list) { List<Ch> out = new ArrayList<>(list); out.sort((a, b) -> Long.compare(copyOrder(a), copyOrder(b))); return out; }

    /**
     * The entries that are sections' names, not channels: a run of marks, or the very name of a section of the
     * subscription that holds other channels («M: STARZPLAY SPORT» beside the section of that name).
     */
    static Set<String> headings(List<Ch> all) {
        Map<String, List<Ch>> sections = new HashMap<>();
        for (Ch c : all) { String k = key(plain(c.category)); List<Ch> l = sections.get(k); if (l == null) sections.put(k, l = new ArrayList<>()); l.add(c); }
        Set<String> out = new HashSet<>();
        for (Ch ch : all) {
            if (separator(ch.name)) { out.add(ch.id); continue; }
            String k = key(plain(ch.name));
            if (k.isEmpty()) continue;
            List<Ch> l = sections.get(k);
            if (l != null) for (Ch o : l) if (!o.id.equals(ch.id)) { out.add(ch.id); break; }
        }
        return out;
    }

    /** The network of a channel's section («M: STARZPLAY SPORT» → starzplay), for a channel whose own name has none. */
    static String catFamily(Ch c) { return trimDigits(aliasKey(plain(c.category))); }

    /** One channel's copies (its key, «bein5»), regular ones only, in the order to try. */
    static List<Ch> familyCopies(String key, List<Ch> all) {
        List<Ch> out = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (Ch c : all) if (!separator(c.name) && !eventChannel(c.name) && aliasKey(c.name).equals(key) && seen.add(c.id)) out.add(c);
        return sortedCopies(out);
    }

    /** A network's numbered channels (bein1, bein2…), each its best copy, by number. */
    static List<Ch> familyChannels(String fam, List<Ch> all) {
        if (fam.isEmpty()) return new ArrayList<>();
        TreeMap<Integer, List<Ch>> byNumber = new TreeMap<>();
        for (Ch c : all) {
            if (separator(c.name) || eventChannel(c.name)) continue;
            String k = aliasKey(c.name);
            if (k.length() <= fam.length() || !k.startsWith(fam)) continue;
            String rest = k.substring(fam.length());
            if (!rest.matches("\\d+")) continue;
            int n = Integer.parseInt(rest);
            List<Ch> l = byNumber.get(n); if (l == null) byNumber.put(n, l = new ArrayList<>()); l.add(c);
        }
        List<Ch> out = new ArrayList<>();
        for (List<Ch> l : byNumber.values()) out.add(sortedCopies(l).get(0));
        return out;
    }

    /** The broadcasters' nearest channel (its number 1, or its one channel): opened when nothing better is known. */
    static List<Ch> nearest(List<String> fams, List<Ch> allIn) {
        List<Ch> all = withoutHeadings(allIn);
        for (String fam : fams) {
            List<Ch> numbered = familyChannels(fam, all);
            if (!numbered.isEmpty()) return familyCopies(aliasKey(numbered.get(0).name), all);
            List<Ch> one = familyCopies(fam, all);
            if (!one.isEmpty()) return one;
        }
        return new ArrayList<>();
    }

    /** Only the channels of these networks (by their names, or by their section's name for a channel whose name has none). */
    static List<Ch> relevant(List<Ch> all, Collection<String> fams) {
        List<Ch> out = new ArrayList<>();
        for (Ch c : all) {
            String k = aliasKey(c.name);
            if (k.isEmpty() ? fams.contains(catFamily(c)) : fams.contains(trimDigits(k))) out.add(c);
        }
        return out;
    }

    /** Whether the subscription's channels hold any of this network («ثمانية» in a section of another name too). */
    static boolean hasFamily(String fam, List<Ch> all) {
        for (Ch c : all) { String k = aliasKey(c.name); if (k.isEmpty() ? fam.equals(catFamily(c)) : fam.equals(trimDigits(k))) return true; }
        return false;
    }

    private static final String[][] SECTION_HINTS = {
        {"thmanyah", "thmanyah|thamanyah|thmanyh|thmanya|thamanya|thamaniya|thmaniya|ثمانيه"}, {"bein", "be ?in|بي ?ان"},
        {"starzplay", "starz|ستارز"}, {"stctv", "\\bstc\\b|اس ?تي ?سي"}, {"mbcaction", "\\bmbc\\b|ام ?بي ?سي"}, {"shahid", "shahid|شاهد"}};
    private static final Pattern[] SECTION_PATTERNS = new Pattern[SECTION_HINTS.length];
    static { for (int i = 0; i < SECTION_HINTS.length; i++) SECTION_PATTERNS[i] = Pattern.compile(SECTION_HINTS[i][1]); }
    private static final Pattern NOT_SPORT_SECTION = Pattern.compile("\\b(vod|on ?demand|films?|movies?|cinema|series|box ?office|kids|junior)\\b|افلام|مسلسلات|سينما");
    private static final Pattern SPORT_SECTION = Pattern.compile("sport|\\bssc\\b|رياض|مباريات|\\bmatch|\\bevents?\\b|\\bppv\\b|\\bleague|دوري");
    private static final Pattern NEAR_SECTION = Pattern.compile("\\bksa\\b|saudi|سعود|\\bsa\\b|\\bar\\b|arab|عرب|خليج|gulf|\\bmena\\b");

    /** The broadcasters a section's name names («STC EXCLUSIVE» → stctv, «AR| beIN SPORTS» → bein); none for films and series. */
    static Set<String> sectionFamilies(String section) {
        Set<String> out = new LinkedHashSet<>();
        String n = normalized(section);
        if (NOT_SPORT_SECTION.matcher(n).find()) return out;
        for (int i = 0; i < SECTION_HINTS.length; i++) if (SECTION_PATTERNS[i].matcher(n).find()) out.add(SECTION_HINTS[i][0]);
        return out;
    }

    /**
     * Where else to look for a broadcaster whose name no section carries: 0 a Saudi or Arabic sports section, 1 another
     * sports section, 2 a Saudi or Arabic section, -1 not at all (films, series, everything else).
     */
    static int sectionOrder(String section) {
        String n = normalized(section);
        if (NOT_SPORT_SECTION.matcher(n).find()) return -1;
        boolean sport = SPORT_SECTION.matcher(n).find(), near = NEAR_SECTION.matcher(n).find();
        return sport && near ? 0 : sport ? 1 : near ? 2 : -1;
    }

    static List<Ch> withoutHeadings(List<Ch> allIn) {
        Set<String> heads = headings(allIn); List<Ch> out = new ArrayList<>();
        for (Ch c : allIn) if (!heads.contains(c.id)) out.add(c);
        return out;
    }

    // ---------------------------------------------------------------- what a guide shows at the match

    static final int CARRIES = 0, UNKNOWN = 1, OTHER_MATCH = 2, OTHER_SPORT = 3, DEAD = 4;

    private static final Pattern RERUN = Pattern.compile("(?i)\\b(replay|replays|rerun|re-run|highlights|re-live|repeat|classic|classics|stories|story|recap)\\b|إعادة|اعادة|ملخص|كلاسيك|قصص|\\(r\\)");
    private static final Pattern VERSUS = Pattern.compile("(?i)\\S\\s+(?:v|vs\\.?|x|×|ضد)\\s+\\S");
    private static final Pattern SPORTS = Pattern.compile("(?i)rugby|رجبي|ركبي|الرغبي|tennis|تنس|basket|السلة|\\bnba\\b|\\bnfl\\b|formula|\\bf1\\b|فورمولا|golf|جولف|غولف|" +
        "cricket|كريكيت|\\bufc\\b|\\bmma\\b|boxing|ملاكمة|\\bwwe\\b|wrestling|مصارعة|volley|الطائرة|handball|كرة اليد|hockey|هوكي|cycling|" +
        "دراجات|motogp|moto ?gp|snooker|سنوكر|darts|baseball|padel|بادل|nascar|indycar|athletics|ألعاب القوى|swimming|سباحة|horse|فروسية|" +
        "sailing|surf|ski\\b|esports|رياضات إلكترونية");

    static boolean isRerun(String title) { return RERUN.matcher(title).find(); }
    static boolean otherSport(String title) { return SPORTS.matcher(title).find(); }
    static boolean otherMatch(String title) { return VERSUS.matcher(title).find(); }

    private static String norm(String s) {
        String n = (s == null ? "" : s).toLowerCase(Locale.ROOT).replace("ـ", "").replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي')
            .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        StringBuilder b = new StringBuilder(" ");
        for (String w : n.split(" ")) {
            if (w.isEmpty() || w.equals("al") || w.equals("fc") || w.equals("sc") || w.equals("cf") || w.equals("afc") || w.equals("club")) continue;
            b.append(w).append(' ');
        }
        return b.toString();
    }

    /** The title names this team, by its English or Arabic name, as whole words. */
    static boolean mentions(String title, String... names) {
        String t = norm(title);
        for (String n : names) { String m = norm(n); if (m.trim().length() >= 3 && t.contains(m)) return true; }
        return false;
    }

    /** A guide programme that covers this kickoff and names both teams. */
    static boolean carries(Prog p, Match m, long now) {
        if (p.end < now) return false;
        if (m.kickoff > 0 && (p.start > m.kickoff + 30 * 60_000L || p.end <= m.kickoff || p.start < m.kickoff - 4 * 3600_000L)) return false;
        return !isRerun(p.title) && mentions(p.title, m.homeEn, m.homeAr) && mentions(p.title, m.awayEn, m.awayAr);
    }

    /** What one channel's guide (all its copies) shows at the match: CARRIES, OTHER_SPORT, OTHER_MATCH or UNKNOWN; the programme's title second. */
    static Object[] status(List<Prog> programmes, Match m, long now) {
        for (Prog p : programmes) if (carries(p, m, now)) return new Object[]{CARRIES, p.title.trim(), ""};
        long at = Math.max(m.kickoff > 0 ? m.kickoff : now, now) + 15 * 60_000L;   // a quarter of an hour into the match
        Prog on = null;
        for (Prog p : programmes) if (p.start <= at && p.end > at) { on = p; break; }
        if (on == null) return new Object[]{UNKNOWN, "", programmes.isEmpty() ? "empty" : "none"};
        String t = on.title.trim();
        if (otherSport(t)) return new Object[]{OTHER_SPORT, t, ""};
        if (isRerun(t) || otherMatch(t)) return new Object[]{OTHER_MATCH, t, ""};
        return new Object[]{UNKNOWN, t, ""};
    }

    // ---------------------------------------------------------------- each match's channel

    /** A stream check: TRUE answers, FALSE refused (dead), null no answer (never counted as dead). */
    interface Probe { Boolean alive(Ch c); }

    static final class Options {
        /** The chosen channel's copies, best first (the player moves to the next one by itself when one fails). */
        final List<Ch> copies;
        /** The broadcasters from the table (network keys) and the chosen channel's network. */
        final List<String> table; final String family;
        /** sure: the chosen channel's guide names the match; guessed: chosen without that (the card writes the broadcaster alone). */
        final boolean sure, guessed;
        /** «none» (not in the table), «rejected» (every channel of the broadcaster shows something else or is dead), «empty» (none in the subscription), «guide», «nearest». */
        final String source;
        final String trace;
        /** The site that named the channel (empty: the guide or nothing). */
        String origin = "";
        final List<Object[]> pool;   // {key, status} of every channel looked at, in order, for spread()
        Options(List<Ch> copies, List<String> table, String family, boolean sure, boolean guessed, String source, String trace, List<Object[]> pool) {
            this.copies = copies; this.table = table; this.family = family; this.sure = sure; this.guessed = guessed; this.source = source; this.trace = trace; this.pool = pool;
        }
        Options with(List<Ch> c, boolean s, boolean g, String src, String note) { return withOrigin(new Options(c, table, c.isEmpty() ? family : family(c.get(0).name).isEmpty() ? family : family(c.get(0).name), s, g, src, trace + note, pool)); }
        private Options withOrigin(Options o) { o.origin = o.sure ? origin : ""; return o; }
    }

    private static String keyOf(Ch c) { String k = aliasKey(c.name); return k.isEmpty() ? "#" + c.id : k; }

    private static List<Ch> copiesFor(String key, List<Ch> all) {
        String id = key.startsWith("#") ? key.substring(1) : key.startsWith("ev:") || key.startsWith("cat:") ? key.substring(key.indexOf(':') + 1) : null;
        if (id != null) { for (Ch c : all) if (c.id.equals(id)) return Collections.singletonList(c); return new ArrayList<>(); }
        return familyCopies(key, all);
    }

    /** Opened only when its own guide names the match: event channels, channels known by their section only, a network's unnumbered channel beside numbered ones. */
    private static boolean guideOnly(String key, List<Ch> all) {
        if (key.startsWith("#")) return false;
        if (key.startsWith("ev:") || key.startsWith("cat:")) return true;
        for (int i = 0; i < key.length(); i++) if (Character.isDigit(key.charAt(i))) return false;
        return !familyChannels(key, all).isEmpty();
    }

    private static String label(String key, List<Ch> all) { List<Ch> c = copiesFor(key, all); return c.isEmpty() ? key : shown(c.get(0).name); }

    /** A channel in the log: its name and the section it came from. */
    private static String labelWithSection(String key, List<Ch> all) {
        List<Ch> c = copiesFor(key, all);
        return c.isEmpty() ? key : shown(c.get(0).name) + " [قسم: " + plain(c.get(0).category).trim() + "]";
    }

    /**
     * Each match's own channel: every channel of the table's broadcasters (by number, its section's channels too) is
     * checked against its guide; one showing another match or another sport is left, one that refuses to play is left
     * (checked only near the kickoff, one at a time, when [probe] is given); the one whose guide names the match is
     * chosen. None does: the first channel that shows nothing else, not sure (guessed).
     */
    static Options options(Match m, List<Ch> allIn, Map<String, List<Prog>> guides, long now, Probe probe) { return options(m, allIn, guides, now, probe, null); }

    /**
     * As above, the sites first ([sites]: {site, channel text, note} in the order to trust them): the first channel a
     * site names that the subscription has is chosen, sure, unless its guide shows another match or another sport at
     * the time (an empty guide is no refusal); its guide naming the match confirms it. No site gives a number: the
     * guides, as before.
     */
    static Options options(Match m, List<Ch> allIn, Map<String, List<Prog>> guides, long now, Probe probe, List<String[]> sites) {
        List<String> table = forCompetition(m.competition);
        List<Ch> mine = relevant(withoutHeadings(allIn), table), all = new ArrayList<>();
        List<String> refused = new ArrayList<>();
        for (Ch c : mine) { String why = rejected(c); if (why == null) all.add(c); else refused.add(plain(c.name) + " [قسم: " + plain(c.category).trim() + "] — مرفوضة: " + why); }
        LinkedHashMap<String, List<Ch>> keys = new LinkedHashMap<>();
        for (String fam : table) {
            for (Ch c : familyChannels(fam, all)) { String k = aliasKey(c.name); if (!keys.containsKey(k)) keys.put(k, familyCopies(k, all)); }
            boolean unnumbered = false;
            for (Ch c : all) if (aliasKey(c.name).equals(fam) && !eventChannel(c.name)) { unnumbered = true; break; }
            if (unnumbered && !keys.containsKey(fam)) keys.put(fam, familyCopies(fam, all));
            for (Ch c : all) if (eventChannel(c.name) && family(c.name).equals(fam) && !keys.containsKey("ev:" + c.id)) keys.put("ev:" + c.id, Collections.singletonList(c));
            for (Ch c : all) if (aliasKey(c.name).isEmpty() && catFamily(c).equals(fam) && !keys.containsKey("cat:" + c.id)) keys.put("cat:" + c.id, Collections.singletonList(c));
        }
        keys.values().removeIf(List::isEmpty);
        LinkedHashMap<String, Object[]> status = new LinkedHashMap<>();
        for (Map.Entry<String, List<Ch>> e : keys.entrySet()) {
            List<Prog> ps = new ArrayList<>(); boolean read = false;
            for (Ch c : e.getValue()) { List<Prog> g = guides.get(c.id); if (g != null) { read = true; ps.addAll(g); } }
            Object[] st = status(ps, m, now);
            status.put(e.getKey(), new Object[]{st[0], st[1], !read ? "unread" : ps.isEmpty() ? "empty" : st[2]});
        }
        // streams are checked only from 35 minutes before the kickoff to the end of the match, a channel's first copies only
        boolean near = m.kickoff - now < 35 * 60_000L && now - m.kickoff < 150 * 60_000L;
        Probe check = near ? probe : null;
        List<String> dead = new ArrayList<>();
        String chosen = null; List<Ch> copies = new ArrayList<>(); boolean sure = false;
        // 1) the sites, in their order
        StringBuilder siteLog = new StringBuilder(); String origin = "", hint = null; boolean confirmed = false;
        if (sites != null) for (String[] site : sites) {
            if (siteLog.length() > 0) siteLog.append("؛ ");
            siteLog.append(site[0]).append(": ");
            if (site[1].isEmpty()) { siteLog.append(site[2]); continue; }
            siteLog.append("«").append(cut(site[1])).append("»");
            if (chosen != null) continue;   // (decided by an earlier site: only said)
            String verdict = null;
            for (String part : site[1].split("\\s*(?:/|،|,|\\+|&| و )\\s*")) {
                String k = aliasKey(part);
                if (k.isEmpty()) { if (verdict == null) verdict = "ليست من قنوات الناقلين الستة"; continue; }
                String f = trimDigits(k);
                if (!table.contains(f)) { verdict = "ليست من ناقل البطولة في الجدول (" + names(table) + ")"; continue; }
                if (k.equals(f)) { if (hint == null) hint = f; verdict = "الناقل بلا رقم القناة"; continue; }
                List<Ch> cs = keys.containsKey(k) ? keys.get(k) : familyCopies(k, all);
                if (cs.isEmpty()) { verdict = "ليست في اشتراكك (أو نسخها من دول أخرى)"; continue; }
                if (!keys.containsKey(k)) { keys.put(k, cs); status.put(k, statusOf(cs, guides, m, now)); }
                Object[] st = status.get(k); int code = (Integer) st[0];
                if (code == OTHER_MATCH || code == OTHER_SPORT) { verdict = "مرفوضة: دليلها يعرض «" + cut((String) st[1]) + "»"; continue; }
                List<Ch> w = working(k, keys, status, check, dead);
                if (w == null) { verdict = "مرفوضة: لا تعمل"; continue; }
                chosen = k; copies = w; sure = true; origin = site[0]; confirmed = code == CARRIES;
                verdict = confirmed ? "✓ اختيرت، وأكّدها الدليل" : "✓ اختيرت (الدليل لا يعرض غيرها)";
                break;
            }
            if (verdict != null) siteLog.append(" → ").append(verdict);
        }
        // 2) the guides, as before
        List<String> carrying = new ArrayList<>();
        for (String k : keys.keySet()) if ((Integer) status.get(k)[0] == CARRIES) carrying.add(k);
        carrying.sort(Comparator.comparingInt(k -> k.startsWith("ev:") || k.startsWith("cat:") ? 3 : guideOnly(k, all) ? 2 : 1));
        if (chosen == null) for (String k : carrying) { List<Ch> w = working(k, keys, status, check, dead); if (w == null) continue; chosen = k; copies = w; sure = true; break; }
        final String nearFam = hint;   // (a site named the broadcaster without its number: its channels first)
        List<String> order = new ArrayList<>(keys.keySet());
        if (nearFam != null) order.sort(Comparator.comparingInt(k -> trimDigits(k).equals(nearFam) ? 0 : 1));
        if (chosen == null) for (String k : order) {
            if ((Integer) status.get(k)[0] != UNKNOWN || guideOnly(k, all)) continue;
            List<Ch> w = working(k, keys, status, check, dead); if (w == null) continue; chosen = k; copies = w; break;
        }
        List<Object[]> pool = new ArrayList<>();
        for (String k : keys.keySet()) pool.add(new Object[]{k, status.get(k)[0]});
        String how = origin.isEmpty() ? " (مؤكدة بالدليل)" : " (من " + origin + (confirmed ? "، وأكّدها الدليل)" : ")");
        String trace = "الناقل: " + (table.isEmpty() ? "— (ليست في الجدول)" : names(table)) + (sites == null ? "" : " · المواقع: " + siteLog)
            + traceOf(table, keys.keySet(), status, all, chosen, sure, how).substring(("الناقل: " + (table.isEmpty() ? "— (ليست في الجدول)" : names(table))).length()) + (dead.isEmpty() ? "" : " · لا تعمل: " + String.join("، ", dead)) + refusedNote(refused);
        String fam = table.isEmpty() ? "" : table.get(0);
        if (chosen == null) {
            String source = table.isEmpty() ? "none" : keys.isEmpty() ? "empty" : "rejected";
            return new Options(new ArrayList<>(), table, fam, false, false, source, trace, pool);
        }
        String chosenFam = chosen.startsWith("ev:") || chosen.startsWith("cat:") ? (family(copies.get(0).name).isEmpty() ? catFamily(copies.get(0)) : family(copies.get(0).name)) : trimDigits(chosen);
        Options o = new Options(copies, table, chosenFam, sure, !sure, sure ? (origin.isEmpty() ? "guide" : "site") : "nearest", trace, pool);
        o.origin = origin;
        return o;
    }

    private static String refusedNote(List<String> refused) {
        if (refused.isEmpty()) return "";
        StringBuilder b = new StringBuilder(" · نسخ دول أخرى: ");
        for (int i = 0; i < refused.size() && i < 12; i++) { if (i > 0) b.append("؛ "); b.append(refused.get(i)); }
        if (refused.size() > 12) b.append(" (و").append(refused.size() - 12).append(" غيرها)");
        return b.toString();
    }

    private static List<Ch> working(String k, Map<String, List<Ch>> keys, Map<String, Object[]> status, Probe probe, List<String> dead) {
        List<Ch> cs = keys.get(k);
        if (probe == null) return cs;
        List<Ch> ok = new ArrayList<>(); int tries = 0;
        for (Ch c : cs) {
            if (ok.isEmpty() && tries < 3) { tries++; if (Boolean.FALSE.equals(probe.alive(c))) { dead.add(plain(c.name)); continue; } }
            ok.add(c);
        }
        if (ok.isEmpty()) { status.put(k, new Object[]{DEAD, ""}); return null; }
        return ok;
    }

    private static String cut(String t) { return t == null ? "" : t.length() > 80 ? t.substring(0, 80) + "…" : t; }

    private static Object[] statusOf(List<Ch> cs, Map<String, List<Prog>> guides, Match m, long now) {
        List<Prog> ps = new ArrayList<>(); boolean read = false;
        for (Ch c : cs) { List<Prog> g = guides.get(c.id); if (g != null) { read = true; ps.addAll(g); } }
        Object[] st = status(ps, m, now);
        return new Object[]{st[0], st[1], !read ? "unread" : ps.isEmpty() ? "empty" : st[2]};
    }

    /** What a channel's guide says at the match, shortly, for the picker: «يعرض «…»», «الدليل فاضي». */
    static String guideNote(List<Ch> cs, Map<String, List<Prog>> guides, Match m, long now) {
        Object[] st = statusOf(cs, guides, m, now); int code = (Integer) st[0]; String t = cut((String) st[1]);
        if (code == CARRIES) return "✓ دليلها يذكر المباراة";
        if (code == OTHER_MATCH || code == OTHER_SPORT) return "✗ دليلها: «" + t + "»";
        return "unread".equals(st[2]) ? "لم يُقرأ دليلها" : "empty".equals(st[2]) ? "الدليل فاضي" : t.isEmpty() ? "الدليل ما فيه شيء وقتها" : "الدليل: «" + t + "»";
    }

    private static String traceOf(List<String> table, Collection<String> keys, Map<String, Object[]> status, List<Ch> all, String chosen, boolean sure, String how) {
        StringBuilder looked = new StringBuilder();
        for (String k : keys) {
            Object[] s = status.get(k);
            int st = (Integer) s[0]; String t = cut((String) s[1]); String note = s.length > 2 ? (String) s[2] : "";
            if ((k.startsWith("ev:") || k.startsWith("cat:")) && st == UNKNOWN) continue;
            if (looked.length() > 0) looked.append("؛ ");
            looked.append(labelWithSection(k, all)).append(' ');
            switch (st) {
                case CARRIES: looked.append("✓ يعرضها: «").append(t).append("»"); break;
                case OTHER_MATCH: looked.append("✗ يعرض غيرها: «").append(t).append("»"); break;
                case OTHER_SPORT: looked.append("✗ رياضة أخرى: «").append(t).append("»"); break;
                case DEAD: looked.append("✗ لا تعمل"); break;
                default: looked.append("unread".equals(note) ? "؟ لم يُقرأ دليلها" : "empty".equals(note) ? "؟ الدليل فاضي"
                    : t.isEmpty() ? "؟ الدليل ما فيه شيء وقت المباراة" : "؟ الدليل يكتب وقت المباراة: «" + t + "»");
            }
        }
        return "الناقل: " + (table.isEmpty() ? "— (ليست في الجدول)" : names(table)) +
            " · فُحصت: " + (looked.length() == 0 ? "لا شيء في الاشتراك" : looked) +
            " · المختارة: " + (chosen == null ? "لا شيء" : labelWithSection(chosen, all) + (sure ? how : " (غير مؤكدة)"));
    }

    /**
     * Two matches at the same time (kickoffs within 100 minutes, neither over) never on one channel. Where they meet,
     * the channel's own guide says which of them it shows; each other one goes to the broadcaster's channel whose guide
     * names it, else to a free one, not sure.
     */
    static void spread(List<Match> list, Map<String, Options> out, List<Ch> allIn, Map<String, List<Prog>> guides, long now) {
        List<Ch> all = allowed(withoutHeadings(allIn));
        List<Match> live = new ArrayList<>();
        for (Match m : list) if (!"post".equals(m.state)) live.add(m);
        live.sort(Comparator.comparingLong(m -> m.kickoff));
        for (Match m : live) {
            String k = first(m, out);
            if (k.isEmpty()) continue;
            List<Match> group = new ArrayList<>(); group.add(m);
            for (Match o : live) if (!o.key.equals(m.key) && near(o, m) && first(o, out).equals(k)) group.add(o);
            if (group.size() < 2) continue;
            Match keeper = null;
            for (Match x : group) if (carriesOn(k, x, all, guides, now)) { keeper = x; break; }
            for (Match x : group) {
                if (x == keeper) continue;
                Options o = out.get(x.key); if (o == null) continue;
                String note = " · مباراة أخرى في الوقت نفسه على " + label(k, all);
                if (keeper == null && x == group.get(0)) { out.put(x.key, o.with(o.copies, o.sure, true, o.source, note + ": رقمها غير مؤكد")); continue; }
                Set<String> taken = new HashSet<>();
                for (Match y : live) if (!y.key.equals(x.key) && near(y, x)) taken.add(first(y, out));
                List<Object[]> pool = o.pool;
                if (pool.isEmpty() && !o.copies.isEmpty()) { pool = new ArrayList<>(); for (Ch c : familyChannels(family(o.copies.get(0).name), all)) pool.add(new Object[]{aliasKey(c.name), UNKNOWN}); }
                String byGuide = null, free = null;
                for (Object[] p : pool) {
                    String pk = (String) p[0]; int st = (Integer) p[1];
                    if (pk.equals(k) || taken.contains(pk)) continue;
                    if (byGuide == null && (st == CARRIES || st == UNKNOWN && carriesOn(pk, x, all, guides, now))) byGuide = pk;
                    if (free == null && st == UNKNOWN && !guideOnly(pk, all)) free = pk;
                }
                if (byGuide != null) { out.put(x.key, o.with(copiesFor(byGuide, all), true, false, "guide", note + " → " + label(byGuide, all) + " (يذكرها دليلها)")); continue; }
                if (free == null) { out.put(x.key, o.with(o.copies, o.sure, true, o.source, note + ": قنوات الناقل كلها مشغولة، رقمها غير مؤكد")); continue; }
                List<Ch> fc = copiesFor(free, all);
                out.put(x.key, o.with(fc.isEmpty() ? o.copies : fc, false, true, "nearest", note + " → " + label(free, all) + " (غير مؤكدة)"));
            }
        }
    }

    private static String first(Match m, Map<String, Options> out) { Options o = out.get(m.key); return o == null || o.copies.isEmpty() ? "" : keyOf(o.copies.get(0)); }
    private static boolean near(Match a, Match b) { return Math.abs(a.kickoff - b.kickoff) < 100 * 60_000L; }
    private static boolean carriesOn(String chKey, Match m, List<Ch> all, Map<String, List<Prog>> guides, long now) {
        for (Ch c : copiesFor(chKey, all)) { List<Prog> g = guides.get(c.id); if (g != null) for (Prog p : g) if (carries(p, m, now)) return true; }
        return false;
    }

    // ---------------------------------------------------------------- names on the cards

    private static final String[][] FAMILY_AR = {{"thmanyah", "ثمانية"}, {"ssc", "إس إس سي"}, {"bein", "بي إن سبورت"}, {"adsports", "أبوظبي الرياضية"},
        {"alkass", "الكأس"}, {"dubaisports", "دبي الرياضية"}, {"shahid", "شاهد سبورت"}, {"starzplay", "ستارز بلاي"}, {"stctv", "إس تي سي"}, {"mbcaction", "إم بي سي أكشن"}};
    private static final String[][] EXTRA_AR = {{"extra", "إكسترا"}, {"max", "ماكس"}, {"premium", "بريميوم"}, {"news", "الإخبارية"}, {"plus", "بلس"}};

    /** A channel's short Arabic name: «F: SHAHID SPORT 1» is «شاهد سبورت ١», «STC: STC TV SPORTS 1 ᴴᴰ» «إس تي سي ١». */
    static String shortArabic(String name) {
        if (name == null || name.trim().isEmpty()) return "";
        String key = aliasKey(name);
        String fam = null, ar = null;
        for (String[] f : FAMILY_AR) if (key.startsWith(f[0])) { fam = f[0]; ar = f[1]; break; }
        if (fam == null) return shown(name);
        String rest = key.substring(fam.length());
        StringBuilder words = new StringBuilder(ar);
        for (String[] e : EXTRA_AR) if (rest.startsWith(e[0])) { words.append(' ').append(e[1]); rest = rest.substring(e[0].length()); }
        if (!rest.isEmpty() && rest.matches("\\d+")) { words.append(' '); for (char c : rest.toCharArray()) words.append((char) ('٠' + (c - '0'))); }
        return words.toString();
    }
}
