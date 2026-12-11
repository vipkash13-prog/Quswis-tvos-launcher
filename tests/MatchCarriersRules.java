package com.techgenius.tvoslauncher;

import java.util.*;

/**
 * The match-channel rules checked on their own (ported from OUSWIS Glass TV's CarriersTest.kt), runnable on the
 * emulator (MatchChannelsInstrumentation) and on a plain JVM (main). Each check throws AssertionError on failure.
 */
final class MatchCarriersRules {
    private MatchCarriersRules() {}
    static final long KICK = 1_800_000_000_000L;

    private static void eq(Object want, Object got, String what) { if (!Objects.equals(want, got)) throw new AssertionError(what + ": expected <" + want + "> got <" + got + ">"); }
    private static void yes(boolean v, String what) { if (!v) throw new AssertionError(what); }

    static MatchCarriers.Match match(String key, String comp, String h, String a, long at) {
        return new MatchCarriers.Match(key, comp, at, "pre", h, "", a, "");
    }
    static MatchCarriers.Match match(String key, String comp, String h, String a) { return match(key, comp, h, a, KICK); }
    static List<MatchCarriers.Prog> on(String t) { return on(t, KICK - 10 * 60_000L, KICK + 110 * 60_000L); }
    static List<MatchCarriers.Prog> on(String t, long from, long to) { List<MatchCarriers.Prog> l = new ArrayList<>(); l.add(new MatchCarriers.Prog(t, from, to)); return l; }
    static MatchCarriers.Ch ch(String id, String name, String cat) { return new MatchCarriers.Ch(id, name, cat); }
    @SafeVarargs static Map<String, List<MatchCarriers.Prog>> guides(Object... kv) {
        Map<String, List<MatchCarriers.Prog>> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) { @SuppressWarnings("unchecked") List<MatchCarriers.Prog> p = (List<MatchCarriers.Prog>) kv[i + 1]; List<MatchCarriers.Prog> old = m.get((String) kv[i]); if (old == null) m.put((String) kv[i], new ArrayList<>(p)); else old.addAll(p); }
        return m;
    }
    static List<String> ids(List<MatchCarriers.Ch> l) { List<String> o = new ArrayList<>(); for (MatchCarriers.Ch c : l) o.add(c.id); return o; }
    static MatchCarriers.Options pick(List<MatchCarriers.Ch> panel, String comp, String h, String a, Map<String, List<MatchCarriers.Prog>> g) {
        return MatchCarriers.options(match("m:" + h, comp, h, a), panel, g, KICK, null);
    }

    /** The six broadcasters' channels of one subscription, as in the Glass TV test. */
    static List<MatchCarriers.Ch> sixPanel() {
        return Arrays.asList(
            ch("11", "THMANYAH.1", "STC EXCLUSIVE ᴴᴰ"), ch("12", "THMANYAH.2", "STC EXCLUSIVE ᴴᴰ"),
            ch("21", "AR| beIN SPORTS 1 HD", "beIN"), ch("22", "AR| beIN SPORTS 2 HD", "beIN"),
            ch("31", "STARZPLAY SPORTS 1", "STARZ"), ch("41", "STC: STC TV SPORTS 1 ᴴᴰ", "STC EXCLUSIVE ᴴᴰ"),
            ch("42", "STC: STC TV SPORTS 2 ᴴᴰ", "STC EXCLUSIVE ᴴᴰ"),
            ch("51", "MBC ACTION ᴴᴰ", "MBC"), ch("61", "SHAHID SPORT 1", "SHAHID"), ch("62", "SHAHID SPORT 2 ʰᵉᵛᶜ", "SHAHID"));
    }

    static void theTable() {
        eq(Arrays.asList("thmanyah"), MatchCarriers.forCompetition("دوري روشن السعودي ksa.1"), "Roshn");
        eq(Arrays.asList("thmanyah"), MatchCarriers.forCompetition("كأس الملك"), "King's Cup");
        eq(Arrays.asList("thmanyah"), MatchCarriers.forCompetition("كأس السوبر السعودي"), "Saudi Super Cup");
        for (String c : new String[]{"الدوري الإنجليزي الممتاز eng.1", "الدوري الإسباني esp.1", "الدوري الفرنسي fra.1", "دوري أبطال أوروبا uefa.champions",
                "دوري أبطال آسيا للنخبة afc.champions", "دوري أبطال آسيا 2", "كأس العالم", "الدوري الأوروبي uefa.europa", "الدوري الاوربي"})
            eq(Arrays.asList("bein"), MatchCarriers.forCompetition(c), c);
        eq(Arrays.asList("stctv", "starzplay"), MatchCarriers.forCompetition("الدوري الإيطالي ita.1"), "Italy");
        eq(Arrays.asList("mbcaction", "shahid"), MatchCarriers.forCompetition("الدوري الألماني"), "Germany");
        yes(MatchCarriers.forCompetition("كأس العالم للأندية").isEmpty(), "Club World Cup is not in the table");
        yes(MatchCarriers.forCompetition("تصفيات كأس العالم - آسيا").isEmpty(), "World Cup qualifiers are not in the table");
        yes(MatchCarriers.forCompetition("مباريات المنتخب السعودي saudi-national").isEmpty(), "national team is not in the table");
        Map<String, List<String>> o = new HashMap<>(); o.put("germany", Arrays.asList("bein")); o.put("italy", new ArrayList<>());
        MatchCarriers.overrides = o;
        try {
            eq(Arrays.asList("bein"), MatchCarriers.forCompetition("الدوري الألماني"), "Settings change");
            yes(MatchCarriers.forCompetition("الدوري الإيطالي").isEmpty(), "Settings: no broadcaster");
        } finally { MatchCarriers.overrides = Collections.emptyMap(); }
        eq(Arrays.asList("stctv", "starzplay"), MatchCarriers.parse("stctv, STARZPLAY,nothing"), "parse");
    }

    static void theSixUnderEverySpelling() {
        String[][] want = {{"THMANYAH.1", "thmanyah1"}, {"STC: THMANYAH.2 ᴴᴰ", "thmanyah2"}, {"SA| THMANYAH 1 HD", "thmanyah1"},
            {"beIN SPORTS 3", "bein3"}, {"AR| beIN SPORTS 5 HD", "bein5"}, {"◉: beIN Sp⚽rts 3", "bein3"},
            {"STC: STC TV SPORTS 1", "stctv1"}, {"STC: STC TV SPORTS 2 ʰᵉᵛᶜ", "stctv2"}, {"SPO: STC 1", "stctv1"}, {"SPO: STC 1 ᴿᴬᵂ", "stctv1"},
            {"STARZPLAY SPORTS 1", "starzplay1"}, {"STC: STARZPLAY SPORTS 2 ᴴᴰ", "starzplay2"}, {"M: STARZPLAY SPORT", "starzplay"},
            {"SHAHID SPORT 1", "shahid1"}, {"F: SHAHID SPORT 2 ʰᵉᵛᶜ", "shahid2"}, {"MBC ACTION", "mbcaction"}, {"MBC ACTION ᴴᴰ", "mbcaction"}};
        for (String[] w : want) eq(w[1], MatchCarriers.aliasKey(w[0]), w[0]);
        eq("", MatchCarriers.aliasKey("MBC 1"), "MBC 1");
        eq("إم بي سي أكشن", MatchCarriers.shortArabic("MBC ACTION ᴴᴰ"), "short name");
        eq("ثمانية ٢", MatchCarriers.shortArabic("STC: THMANYAH.2 ᴴᴰ"), "short name 2");
    }

    static void whatAGuideShows() {
        MatchCarriers.Match juve = match("1", "الدوري الإيطالي", "Juventus", "Roma");
        eq(MatchCarriers.OTHER_SPORT, MatchCarriers.status(on("Rugby: Italy v France"), juve, KICK)[0], "rugby");
        eq(MatchCarriers.OTHER_MATCH, MatchCarriers.status(on("Serie A: Lazio vs Napoli"), juve, KICK)[0], "another match");
        eq(MatchCarriers.CARRIES, MatchCarriers.status(on("Serie A: Juventus vs Roma"), juve, KICK)[0], "the match");
        eq(MatchCarriers.UNKNOWN, MatchCarriers.status(on("STARZPLAY SPORTS - Live"), juve, KICK)[0], "plain title");
        eq(MatchCarriers.UNKNOWN, MatchCarriers.status(new ArrayList<>(), juve, KICK)[0], "no guide");
        eq(MatchCarriers.UNKNOWN, MatchCarriers.status(on("Rugby", KICK - 5 * 3600_000L, KICK - 3 * 3600_000L), juve, KICK)[0], "long over");
    }

    /** «M: STARZPLAY SPORT» is a section, «#####» a separator; rugby and another match are left. */
    static void aSectionIsNoChannelAndRugbyIsNoMatch() {
        String sec = "M: STARZPLAY SPORT";
        List<MatchCarriers.Ch> panel = Arrays.asList(ch("1", "M: STARZPLAY SPORT", sec), ch("2", "M: SPORT 1", sec), ch("3", "M: SPORT 2", sec),
            ch("4", "##### STARZPLAY #####", "SPORT"), ch("5", "STARZPLAY SPORTS 1", "SPORT"), ch("6", "STARZPLAY SPORTS 2", "SPORT"));
        eq(new HashSet<>(Arrays.asList("1", "4")), MatchCarriers.headings(panel), "headings");
        MatchCarriers.Match juve = match("1", "الدوري الإيطالي", "Juventus", "Roma");
        MatchCarriers.Options o = MatchCarriers.options(juve, panel, guides("1", on("Rugby: Italy v France"), "2", on("Rugby: Italy v France"), "5", on("Serie A: Lazio vs Napoli"), "3", on("Serie A: Juventus vs Roma")), KICK, null);
        eq(Arrays.asList("3"), ids(o.copies), "its section channel whose guide names it");
        yes(!o.guessed, "sure");
        yes(o.trace.contains("رياضة أخرى") && o.trace.contains("يعرض غيرها"), "trace has the reasons: " + o.trace);
        MatchCarriers.Options o2 = MatchCarriers.options(juve, panel, guides("1", on("Rugby"), "2", on("Rugby: Italy v France"), "5", on("Serie A: Lazio vs Napoli")), KICK, null);
        eq("6", o2.copies.get(0).id, "nearest that shows nothing else");
        yes(o2.guessed, "guessed");
    }

    // ---- one check per broadcaster

    static void thmanyah() {
        MatchCarriers.Options o = pick(sixPanel(), "دوري روشن السعودي", "Al Hilal", "Al Nassr", guides("11", on("Al Ahli vs Al Fateh"), "12", on("Al Hilal vs Al Nassr")));
        eq("12", o.copies.get(0).id, "Thmanyah: the channel whose guide names the match");
        yes(o.sure && "thmanyah".equals(o.family), "Thmanyah sure");
        MatchCarriers.Options k = pick(sixPanel(), "كأس الملك", "Al Ittihad", "Al Shabab", new HashMap<>());
        eq("11", k.copies.get(0).id, "King's Cup unconfirmed: Thmanyah's first channel");
        yes(k.guessed, "King's Cup guessed");
    }
    static void bein() {
        eq("22", pick(sixPanel(), "الدوري الإسباني", "Barcelona", "Sevilla", guides("22", on("Barcelona vs Sevilla"))).copies.get(0).id, "beIN Spain");
        eq("21", pick(sixPanel(), "دوري أبطال أوروبا", "Arsenal", "Inter", guides("21", on("Champions League: Arsenal v Inter"), "22", on("Real Madrid vs PSG"))).copies.get(0).id, "beIN Champions League");
        List<MatchCarriers.Ch> withFilms = new ArrayList<>(sixPanel()); withFilms.add(0, ch("90", "BEIN OD FILMS 1", "beIN")); withFilms.add(1, ch("91", "beIN SPORTS CONNECT", "beIN"));
        MatchCarriers.Options o = pick(withFilms, "الدوري الإنجليزي", "Arsenal", "Chelsea", new HashMap<>());
        eq("21", o.copies.get(0).id, "beIN: never films, never a platform's name");
    }
    static void stctv() {
        eq("42", pick(sixPanel(), "الدوري الإيطالي", "Milan", "Inter", guides("42", on("Milan vs Inter"))).copies.get(0).id, "STC TV");
        MatchCarriers.Options o = pick(sixPanel(), "الدوري الإيطالي", "Napoli", "Lazio", new HashMap<>());
        eq("41", o.copies.get(0).id, "Italy unconfirmed: STC first");
        yes(o.guessed && "stctv".equals(o.family), "STC guessed");
    }
    static void starzplay() {
        eq("31", pick(sixPanel(), "الدوري الإيطالي", "Juventus", "Roma", guides("31", on("Juventus vs Roma"), "41", on("Lazio vs Napoli"))).copies.get(0).id, "STARZPLAY");
        MatchCarriers.Options o = pick(sixPanel(), "الدوري الإيطالي", "Torino", "Genoa", guides("41", on("Rugby: Italy v France"), "42", on("Milan vs Inter")));
        eq("31", o.copies.get(0).id, "STC's channels busy: STARZPLAY, not sure");
        yes(o.guessed && "starzplay".equals(o.family), "STARZPLAY guessed");
    }
    static void mbcaction() {
        eq("51", pick(sixPanel(), "الدوري الألماني", "Bayern", "Dortmund", guides("51", on("Bayern vs Dortmund"))).copies.get(0).id, "MBC ACTION");
        eq("51", pick(sixPanel(), "الدوري الألماني", "Leverkusen", "Stuttgart", new HashMap<>()).copies.get(0).id, "Germany unconfirmed: MBC ACTION first");
    }
    static void shahid() {
        eq("62", pick(sixPanel(), "الدوري الألماني", "Leipzig", "Freiburg", guides("62", on("Leipzig vs Freiburg"), "51", on("Bayern vs Dortmund"))).copies.get(0).id, "Shahid");
        MatchCarriers.Options all = pick(sixPanel(), "الدوري الألماني", "Mainz", "Bochum", guides("51", on("Bayern vs Dortmund"), "61", on("Tennis: Final"), "62", on("Leipzig vs Freiburg")));
        eq("rejected", all.source, "every channel shows something else");
        yes(all.copies.isEmpty(), "nothing opens when all are rejected");
        yes(pick(sixPanel(), "كأس العالم للأندية", "Al Ain", "Wydad", new HashMap<>()).copies.isEmpty(), "not in the table: nothing");
    }

    /** A copy that refuses is left; a channel none of whose copies answer is left; no answer is never dead; far from the kickoff nothing is checked. */
    static void aDeadChannelIsLeft() {
        List<MatchCarriers.Ch> panel = Arrays.asList(ch("61", "SHAHID SPORT 1 HD", "SHAHID"), ch("63", "F: SHAHID SPORT 1 SD", "SHAHID"), ch("62", "SHAHID SPORT 2", "SHAHID"));
        MatchCarriers.Match m = match("9", "الدوري الألماني", "Leipzig", "Freiburg");
        Map<String, List<MatchCarriers.Prog>> g = guides("61", on("Leipzig vs Freiburg"));
        eq(Arrays.asList("61", "63"), ids(MatchCarriers.options(m, panel, g, KICK, null).copies), "no check: both copies");
        eq(Arrays.asList("63"), ids(MatchCarriers.options(m, panel, g, KICK, c -> !c.id.equals("61")).copies), "first copy refused: the next copy");
        MatchCarriers.Options o2 = MatchCarriers.options(m, panel, g, KICK, c -> c.id.equals("62"));
        eq(Arrays.asList("62"), ids(o2.copies), "every copy refused: another channel");
        yes(o2.guessed && o2.trace.contains("لا تعمل"), "dead channel in the trace: " + o2.trace);
        eq(Arrays.asList("61", "63"), ids(MatchCarriers.options(m, panel, g, KICK, c -> null).copies), "no answer is never dead");
        int[] asked = {0};
        MatchCarriers.options(m, panel, g, KICK - 3 * 3600_000L, c -> { asked[0]++; return false; });
        eq(0, asked[0], "far from the kickoff nothing is checked");
    }

    static void aPlatformIsNoChannelAndFilmsAreNoSport() {
        for (String n : new String[]{"BEIN OD FILMS 1", "beIN MOVIES 2", "beIN DRAMA", "SHAHID VOD 1", "MBC ACTION ON DEMAND"}) eq("", MatchCarriers.aliasKey(n), n);
        yes(MatchCarriers.platformName("beIN SPORTS CONNECT") && MatchCarriers.platformName("Starz Play App"), "platform names");
        List<MatchCarriers.Ch> panel = Arrays.asList(ch("1", "BEIN OD FILMS 1", "beIN"), ch("2", "AR| beIN SPORTS 1 HD", "beIN"), ch("3", "AR| beIN SPORTS 2 HD", "beIN"), ch("4", "beIN SPORTS CONNECT", "beIN"));
        eq("2", MatchCarriers.nearest(Arrays.asList("bein"), panel).get(0).id, "nearest beIN");
        yes(MatchCarriers.nearest(Arrays.asList("thmanyah"), panel).isEmpty(), "no Thmanyah in this panel");
        MatchCarriers.Options o = MatchCarriers.options(match("c", "الدوري الإنجليزي", "Arsenal", "Chelsea"), panel, guides("3", on("Arsenal vs Chelsea")), KICK, null);
        eq("3", o.copies.get(0).id, "its guide's channel, never films or the platform");
    }

    static void neverOneChannelForTwoMatchesAtOnce() {
        List<MatchCarriers.Ch> panel = new ArrayList<>(); for (int i = 1; i <= 4; i++) panel.add(ch("" + i, "AR| beIN SPORTS " + i + " HD", "Sports"));
        MatchCarriers.Match a = match("a", "الدوري الإنجليزي", "Arsenal", "Chelsea"), b = match("b", "الدوري الإنجليزي", "Liverpool", "Everton", KICK + 30 * 60_000L);
        Map<String, List<MatchCarriers.Prog>> g = guides("1", on("Arsenal vs Chelsea"), "1", on("Liverpool vs Everton"));
        Map<String, MatchCarriers.Options> out = new HashMap<>();
        for (MatchCarriers.Match m : Arrays.asList(a, b)) out.put(m.key, MatchCarriers.options(m, panel, g, KICK, null));
        MatchCarriers.spread(Arrays.asList(a, b), out, panel, g, KICK);
        eq("1", out.get("a").copies.get(0).id, "the first its guide names keeps it");
        yes(!"1".equals(out.get("b").copies.get(0).id), "the other never on the same channel");
        yes(out.get("b").guessed, "the moved one is not sure");
    }

    /** Which sections are a broadcaster's, and where to look for one no section names. */
    static void theBroadcastersSections() {
        yes(MatchCarriers.sectionFamilies("STC EXCLUSIVE ᴴᴰ").contains("stctv"), "STC's section");
        yes(MatchCarriers.sectionFamilies("AR| beIN SPORTS").contains("bein"), "beIN's section");
        yes(MatchCarriers.sectionFamilies("M: STARZPLAY SPORT").contains("starzplay"), "STARZPLAY's section");
        yes(MatchCarriers.sectionFamilies("ثمانية الرياضية").contains("thmanyah"), "Thmanyah's section in Arabic");
        yes(MatchCarriers.sectionFamilies("BEIN OD FILMS").isEmpty() && MatchCarriers.sectionFamilies("MBC Series").isEmpty(), "films and series sections are no broadcaster's");
        eq(0, MatchCarriers.sectionOrder("KSA| SPORTS"), "a Saudi sports section first");
        eq(1, MatchCarriers.sectionOrder("UK| SPORTS 7"), "another sports section next");
        eq(2, MatchCarriers.sectionOrder("AR| GENERAL"), "an Arabic section last");
        eq(-1, MatchCarriers.sectionOrder("أفلام عربية"), "films never");
        eq(-1, MatchCarriers.sectionOrder("EN| ENTERTAINMENT 4"), "other sections never");
    }

    /** Al Qadsiah × Al Fateh, written in Arabic in Thmanyah 2's guide: Thmanyah 2, sure. */
    static void qadsiahOnThmanyah2() {
        List<MatchCarriers.Ch> panel = new ArrayList<>();
        for (int i = 1; i <= 4; i++) { panel.add(ch("t" + i, "KSA| THMANYAH " + i + " HD", "KSA| SPORTS")); panel.add(ch("f" + i, "F: THMANYAH " + i + " SD", "AR| SPORTS")); }
        MatchCarriers.Match m = new MatchCarriers.Match("q", "دوري روشن السعودي ksa.1", KICK, "pre", "Al Qadsiah", "القادسية", "Al Fateh", "الفتح");
        MatchCarriers.Options o = MatchCarriers.options(m, panel, guides("t1", on("دوري روشن: الهلال × النصر"), "t2", on("دوري روشن السعودي: القادسية × الفتح"), "t3", on("استوديو ثمانية")), KICK, null);
        yes(o.sure && !o.guessed, "sure: " + o.trace);
        eq("f2", o.copies.get(0).id, "Thmanyah 2's copy in the «AR|» section first (AR| wins over anything)");
        eq("ثمانية ٢", MatchCarriers.shortArabic(o.copies.get(0).name), "the card's channel");
        MatchCarriers.Options en = MatchCarriers.options(m, panel, guides("f2", on("Roshn League: Al Qadsiah vs Al Fateh")), KICK, null);
        eq("ثمانية ٢", MatchCarriers.shortArabic(en.copies.get(0).name), "the English guide too: " + en.trace);
    }

    /** A subscription of 30,000 channels: only the broadcaster's are looked at, quickly. */
    static void aBigSubscriptionIsQuick() {
        List<MatchCarriers.Ch> big = new ArrayList<>();
        for (int s = 0; s < 300; s++) for (int i = 0; i < 100; i++) big.add(ch("b" + s + "_" + i, (s % 3 == 0 ? "UK| SKY SPORTS " : "EN| CHANNEL ") + s + "-" + i + " HD", "SECTION " + s));
        for (int i = 1; i <= 6; i++) big.add(ch("t" + i, "KSA| THMANYAH " + i + " HD", "KSA| SPORTS"));
        MatchCarriers.Match m = new MatchCarriers.Match("q", "دوري روشن السعودي ksa.1", KICK, "pre", "Al Qadsiah", "القادسية", "Al Fateh", "الفتح");
        long t0 = System.nanoTime();
        List<MatchCarriers.Ch> mine = MatchCarriers.relevant(big, Arrays.asList("thmanyah"));
        MatchCarriers.Options o = MatchCarriers.options(m, mine, guides("t2", on("القادسية × الفتح")), KICK, null);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        eq(6, mine.size(), "Thmanyah's channels only");
        eq("t2", o.copies.get(0).id, "Thmanyah 2");
        yes(ms < 5000, "too slow: " + ms + " ms");
    }

    /** Arabic copies only, for every broadcaster: other countries' copies are refused and said so in the log. */
    static void arabicCopiesOnly() {
        yes("فرنسية".equals(MatchCarriers.country("FR| beIN SPORTS 1 HD")) && "تركية".equals(MatchCarriers.country("TURKEY SPORTS")), "countries");
        yes(MatchCarriers.country("AR| beIN SPORTS 1 HD") == null && MatchCarriers.country("beIN SPORTS 1") == null && MatchCarriers.country("THMANYAH.1") == null, "no country");
        yes(MatchCarriers.foreignSection("FR| beIN SPORTS") != null && MatchCarriers.foreignSection("AR| beIN SPORTS") == null && MatchCarriers.foreignSection("STC EXCLUSIVE ᴴᴰ") == null, "sections");
        List<MatchCarriers.Ch> panel = Arrays.asList(ch("f1", "FR| beIN SPORTS 1 HD", "SPORTS"), ch("t1", "beIN SPORTS 1 HD", "TURKEY SPORTS"),
            ch("n1", "beIN SPORTS 1 HD", "SPORTS"), ch("a1", "beIN SPORTS 1", "ARABIC SPORTS"), ch("u2", "UK: beIN SPORTS 2", "SPORTS"));
        MatchCarriers.Options o = MatchCarriers.options(match("ar", "الدوري الإنجليزي", "Arsenal", "Chelsea"), panel, guides("n1", on("Arsenal vs Chelsea")), KICK, null);
        eq(Arrays.asList("a1", "n1"), ids(o.copies), "the Arabic copy first, then the one of no country, never the French or Turkish ones");
        yes(o.trace.contains("مرفوضة: فرنسية") && o.trace.contains("مرفوضة: تركية") && o.trace.contains("مرفوضة: بريطانية"), "refused in the log: " + o.trace);
        yes(!o.trace.split(" · نسخ دول أخرى")[0].contains("beIN SPORTS 2"), "beIN 2 exists only in a British copy: " + o.trace);
        List<MatchCarriers.Ch> thm = Arrays.asList(ch("x", "TR| THMANYAH 1", "TR| SPORTS"), ch("y", "THMANYAH 1", "STC EXCLUSIVE ᴴᴰ"));
        eq("y", MatchCarriers.nearest(Arrays.asList("thmanyah"), MatchCarriers.allowed(thm)).get(0).id, "every broadcaster: Thmanyah too");
    }

    /** «AR|» is the strongest mark; a section starting with another country's code is refused; the log names each channel's section. */
    static void arPrefixFirst() {
        yes(MatchCarriers.arPrefix("AR| BEIN SPORTS 8K & 4K") && MatchCarriers.arPrefix("AR: beIN SPORTS 1") && !MatchCarriers.arPrefix("ARSENAL TV"), "AR| marks");
        eq("فرنسية", MatchCarriers.foreignSection("FR| beIN SPORTS ARABIC"), "a section starting with FR| is refused even if it says Arabic");
        eq("تركية", MatchCarriers.foreignSection("TR| SPORTS"), "TR|");
        eq("بريطانية", MatchCarriers.foreignSection("UK| SPORTS"), "UK|");
        yes(MatchCarriers.foreignSection("AR| BEIN SPORTS F⚽") == null && MatchCarriers.foreignSection("F: SPORTS") == null && MatchCarriers.foreignSection("M: STARZPLAY SPORT") == null, "AR| and F: / M: are no country");
        eq(0, MatchCarriers.sectionRank("AR| BEIN SPORTS 8K & 4K"), "AR| sections first");
        eq(1, MatchCarriers.sectionRank("ARABIC SPORTS"), "other Arabic sections next");
        eq(2, MatchCarriers.sectionRank("SPORTS"), "the rest last");
        List<MatchCarriers.Ch> panel = Arrays.asList(ch("g1", "beIN SPORTS 1 HD", "ARABIC SPORTS"), ch("n1", "beIN SPORTS 1 HD", "SPORTS"),
            ch("a1", "F: beIN SPORTS 1 HD", "AR| BEIN SPORTS F⚽"), ch("f1", "FR| beIN SPORTS 1 HD", "AR| BEIN SPORTS F⚽"), ch("t1", "beIN SPORTS 1", "TR| SPORTS"));
        MatchCarriers.Options o = MatchCarriers.options(match("ap", "الدوري الإسباني", "Barcelona", "Sevilla"), panel, guides(), KICK, null);
        eq(Arrays.asList("a1", "g1", "n1"), ids(o.copies), "AR| first, then Arabic, then no country");
        yes(o.trace.contains("[قسم: AR| BEIN SPORTS Fo]") && o.trace.contains("FR| beIN SPORTS 1 HD [قسم: AR| BEIN SPORTS Fo] — مرفوضة: فرنسية")
            && o.trace.contains("[قسم: TR| SPORTS] — مرفوضة: تركية"), "the sections in the log: " + o.trace);
    }

    /** The sites first: their number opens, an empty guide is no refusal, a guide showing another match is. */
    static void sitesFirst() {
        List<MatchCarriers.Ch> panel = new ArrayList<>(); for (int i = 1; i <= 4; i++) panel.add(ch("t" + i, "THMANYAH " + i + " HD", "AR| SPORTS"));
        MatchCarriers.Match m = new MatchCarriers.Match("s", "دوري روشن السعودي ksa.1", KICK, "pre", "Al Qadsiah", "القادسية", "Al Fateh", "الفتح");
        List<String[]> yallaTwo = Arrays.asList(new String[]{"يلا كورة", "ثمانية 2", ""}, new String[]{"كووورة", "", "لم تُذكر المباراة"}, new String[]{"فوت موب", "", "لم تُذكر المباراة"});
        MatchCarriers.Options o = MatchCarriers.options(m, panel, guides("t3", new ArrayList<MatchCarriers.Prog>()), KICK, null, yallaTwo);
        eq("t2", o.copies.get(0).id, "Yallakora's Thmanyah 2 with no guide at all");
        yes(o.sure && !o.guessed && "يلا كورة".equals(o.origin), "sure, from Yallakora: " + o.trace);
        yes(o.trace.contains("يلا كورة: «ثمانية 2» → ✓ اختيرت") && o.trace.contains("كووورة: لم تُذكر المباراة") && o.trace.contains("(من يلا كورة)"), "the sites in the log: " + o.trace);
        MatchCarriers.Options c = MatchCarriers.options(m, panel, guides("t2", on("القادسية × الفتح")), KICK, null, yallaTwo);
        yes(c.trace.contains("وأكّدها الدليل"), "the guide confirms: " + c.trace);
        List<String[]> wrong = Arrays.asList(new String[]{"يلا كورة", "ثمانية 1", ""}, new String[]{"كووورة", "Thmanyah", ""}, new String[]{"فوت موب", "ثمانية 3", ""});
        MatchCarriers.Options r = MatchCarriers.options(m, panel, guides("t1", on("الهلال × النصر")), KICK, null, wrong);
        eq("t3", r.copies.get(0).id, "Yallakora's channel shows another match: FotMob's");
        yes(r.trace.contains("يلا كورة: «ثمانية 1» → مرفوضة: دليلها يعرض «الهلال × النصر»") && r.trace.contains("كووورة: «Thmanyah» → الناقل بلا رقم القناة") && "فوت موب".equals(r.origin), "refused by the guide: " + r.trace);
        List<String[]> none = Arrays.asList(new String[]{"يلا كورة", "", "المباراة بلا قناة"}, new String[]{"كووورة", "", "لم تُذكر المباراة"}, new String[]{"فوت موب", "", "تعذّرت القراءة (HTTP 403)"});
        MatchCarriers.Options n = MatchCarriers.options(m, panel, guides(), KICK, null, none);
        yes(!n.sure && n.guessed, "no number anywhere: not sure (the viewer picks): " + n.trace);
        List<String[]> other = Arrays.asList(new String[]{"يلا كورة", "SSC 1", ""}, new String[]{"كووورة", "", ""}, new String[]{"فوت موب", "", ""});
        MatchCarriers.Options x = MatchCarriers.options(m, panel, guides(), KICK, null, other);
        yes(!x.sure && x.trace.contains("ليست من ناقل البطولة"), "a channel of another network: " + x.trace);
    }

    /** The log says what each channel's guide writes at the match, or that it is empty. */
    static void theGuideInTheLog() {
        List<MatchCarriers.Ch> panel = new ArrayList<>(); for (int i = 1; i <= 4; i++) panel.add(ch("t" + i, "THMANYAH " + i + " HD", "KSA| SPORTS"));
        MatchCarriers.Match m = new MatchCarriers.Match("g", "دوري روشن السعودي ksa.1", KICK, "pre", "Al Qadsiah", "القادسية", "Al Fateh", "الفتح");
        Map<String, List<MatchCarriers.Prog>> g = guides("t1", on("الدوري السعودي: الهلال × النصر"), "t2", on("Roshn Saudi League - Live"), "t3", new ArrayList<MatchCarriers.Prog>());
        MatchCarriers.Options o = MatchCarriers.options(m, panel, g, KICK, null);
        yes(o.trace.contains("الدليل يكتب وقت المباراة: «Roshn Saudi League - Live»"), "the guide's words: " + o.trace);
        yes(o.trace.contains("الدليل فاضي") && o.trace.contains("لم يُقرأ دليلها") && o.trace.contains("يعرض غيرها: «الدوري السعودي: الهلال × النصر»"), "empty, unread, another match: " + o.trace);
    }

    /** Every check, in order; returns the names that passed. */
    static List<String> runAll() {
        List<String> passed = new ArrayList<>();
        Object[][] checks = {
            {"TABLE", (Runnable) MatchCarriersRules::theTable}, {"SPELLINGS", (Runnable) MatchCarriersRules::theSixUnderEverySpelling},
            {"GUIDE_STATUS", (Runnable) MatchCarriersRules::whatAGuideShows}, {"SECTIONS_AND_RUGBY", (Runnable) MatchCarriersRules::aSectionIsNoChannelAndRugbyIsNoMatch},
            {"BROADCASTER_THMANYAH", (Runnable) MatchCarriersRules::thmanyah}, {"BROADCASTER_BEIN", (Runnable) MatchCarriersRules::bein},
            {"BROADCASTER_STCTV", (Runnable) MatchCarriersRules::stctv}, {"BROADCASTER_STARZPLAY", (Runnable) MatchCarriersRules::starzplay},
            {"BROADCASTER_MBCACTION", (Runnable) MatchCarriersRules::mbcaction}, {"BROADCASTER_SHAHID", (Runnable) MatchCarriersRules::shahid},
            {"DEAD_AND_SILENT", (Runnable) MatchCarriersRules::aDeadChannelIsLeft}, {"FILMS_AND_PLATFORMS", (Runnable) MatchCarriersRules::aPlatformIsNoChannelAndFilmsAreNoSport},
            {"ONE_CHANNEL_PER_TIME", (Runnable) MatchCarriersRules::neverOneChannelForTwoMatchesAtOnce},
            {"BROADCASTER_SECTIONS", (Runnable) MatchCarriersRules::theBroadcastersSections}, {"QADSIAH_ON_THMANYAH_2", (Runnable) MatchCarriersRules::qadsiahOnThmanyah2},
            {"BIG_SUBSCRIPTION_QUICK", (Runnable) MatchCarriersRules::aBigSubscriptionIsQuick},
            {"ARABIC_COPIES_ONLY", (Runnable) MatchCarriersRules::arabicCopiesOnly}, {"GUIDE_IN_THE_LOG", (Runnable) MatchCarriersRules::theGuideInTheLog},
            {"AR_PREFIX_FIRST", (Runnable) MatchCarriersRules::arPrefixFirst}, {"SITES_FIRST", (Runnable) MatchCarriersRules::sitesFirst}};
        for (Object[] c : checks) {
            try { ((Runnable) c[1]).run(); } catch (AssertionError e) { throw new AssertionError(c[0] + ": " + e.getMessage(), e); }
            passed.add((String) c[0]);
        }
        return passed;
    }

    public static void main(String[] args) { for (String p : runAll()) System.out.println("OK " + p); }
}
