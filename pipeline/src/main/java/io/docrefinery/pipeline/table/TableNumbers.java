package io.docrefinery.pipeline.table;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 統計表儲存格的數值解析。政府統計表的特性：
 * <ul>
 *   <li>千分位用空白（「11 462」）或逗號；全形數字（「６９年」）；</li>
 *   <li>缺值記號「-」「—」「…」「x」；括號值「( 0.06)」為與上期差；</li>
 *   <li>解析引擎偶爾把兩列併成一格（「11 580 11 635」），需依已知列數拆開。</li>
 * </ul>
 */
public final class TableNumbers {

    /** 單一數值：可帶負號、括號；千分位為空白或逗號（第一組 1～3 位、其後每組 3 位）；可有小數。 */
    private static final Pattern SINGLE = Pattern.compile(
            "^\\(?\\s*[-−]?\\s*(?:\\d{1,3}(?:[ ,]\\d{3})+|\\d+)(?:\\.\\d+)?\\s*\\)?$");
    /** 缺值記號。 */
    private static final Pattern MISSING = Pattern.compile("^(?:-|—|–|－|…|\\.\\.\\.|x|X|\\*)$");

    private TableNumbers() {
    }

    /**
     * 一格的進階解讀結果。
     *
     * @param value     數值（截斷值時為界限值，例如「&lt;0.1」的 0.1）
     * @param unit      格內寫明的單位（%、‰），沒有為 null
     * @param error     ±後的誤差，沒有為 null
     * @param qualifier 截斷符號（&lt;、&gt;、≦、≧、&lt;=、&gt;=），沒有為 null；有值時 value 不是精確值
     * @param note      數值後的附註記號（a、*、†、上標數字），沒有為 null
     */
    public record Reading(BigDecimal value, String unit, BigDecimal error, String qualifier, String note) {
    }

    /** 單一數值本體（不錨定），供組合用。 */
    private static final String NUM = "\\(?\\s*-?\\s*(?:\\d{1,3}(?:[ ,]\\d{3})+|\\d+)(?:\\.\\d+)?\\s*\\)?";
    /**
     * 進階寫法：[p] [截斷符號] 數值 [×10^指數 | E指數] [%|‰] [± 誤差 [%|‰]]。
     * 上標指數與附註記號先在 read() 前處理掉。
     */
    private static final Pattern READ = Pattern.compile(
            "^(?:[pP]\\s*)?(?<q><=|>=|≦|≧|≤|≥|<|>)?\\s*(?<n>" + NUM + ")"
                    + "(?:\\s*[×xX*·]\\s*10\\s*\\^\\s*(?<exp>[-+]?\\d+)|[eE](?<e>[-+]?\\d+))?"
                    + "\\s*(?<u>%|‰)?"
                    + "(?:\\s*±\\s*(?<err>\\d+(?:\\.\\d+)?)\\s*(?<u2>%|‰)?)?$");
    /** 「10」後面的上標指數（10⁵、10⁻³）。 */
    private static final Pattern SUP_EXP = Pattern.compile("10([⁻⁺]?[⁰¹²³⁴⁵⁶⁷⁸⁹]+)");
    /** 結尾的附註記號：上標數字或字母、†‡*、單一小寫字母。 */
    private static final Pattern NOTE = Pattern.compile("^(?<body>.*?\\d[%‰]?)\\s*(?<note>[⁰¹²³⁴⁵⁶⁷⁸⁹]|[ᵃᵇᶜᵈᵉ]|[†‡*]|[a-z])$");
    private static final String SUP_DIGITS = "⁰¹²³⁴⁵⁶⁷⁸⁹";
    private static final String SUP_LETTERS = "ᵃᵇᶜᵈᵉ";

    /**
     * 解讀一格的數值（含科學記號、%／‰、±誤差、截斷值、附註記號）；不是單一數值回傳 null。
     * 一般數值的結果與 {@link #parse} 相同。
     */
    public static Reading read(String raw) {
        String s = halfWidth(raw);
        if (s.isEmpty() || isMissing(s)) {
            return null;
        }
        // 10 後面的上標轉成 ^指數（10⁻³ → 10^-3），剩下結尾的上標才是附註
        Matcher sup = SUP_EXP.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (sup.find()) {
            sup.appendReplacement(sb, "10^" + plainSuperscript(sup.group(1)));
        }
        sup.appendTail(sb);
        s = sb.toString();
        String note = null;
        Matcher n = NOTE.matcher(s);
        if (n.matches() && !s.matches(".*[eE][-+]?\\d+$")) {
            note = plainSuperscript(n.group("note"));
            s = n.group("body");
        }
        Matcher m = READ.matcher(s);
        if (!m.matches()) {
            return null;
        }
        BigDecimal v = parse(m.group("n"));
        if (v == null) {
            return null;
        }
        String exp = m.group("exp") != null ? m.group("exp") : m.group("e");
        if (exp != null) {
            v = v.scaleByPowerOfTen(Integer.parseInt(exp.replace("+", "")));
        }
        String unit = m.group("u") != null ? m.group("u") : m.group("u2");
        BigDecimal err = m.group("err") == null ? null : new BigDecimal(m.group("err"));
        return new Reading(v, unit, err, m.group("q"), note);
    }

    /** 上標數字、正負號、字母轉成一般字元。 */
    private static String plainSuperscript(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            int d = SUP_DIGITS.indexOf(c);
            int l = SUP_LETTERS.indexOf(c);
            sb.append(d >= 0 ? (char) ('0' + d) : l >= 0 ? (char) ('a' + l) : c == '⁻' ? '-' : c == '⁺' ? '+' : c);
        }
        return sb.toString();
    }

    /** 全形數字、符號轉半形，去頭尾空白。 */
    public static String halfWidth(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if (c >= '０' && c <= '９') {
                sb.append((char) (c - '０' + '0'));
            } else if (c == '．') {
                sb.append('.');
            } else if (c == '－' || c == '−') {
                sb.append('-');
            } else if (c == '％') {
                sb.append('%');
            } else if (c == '，') {
                sb.append(',');
            } else if (c == '　') {
                sb.append(' ');
            } else {
                sb.append(c);
            }
        }
        return sb.toString().strip();
    }

    /** 是否為缺值記號。 */
    public static boolean isMissing(String raw) {
        return MISSING.matcher(halfWidth(raw)).matches();
    }

    /** 是否看起來是數值格（單一數值或缺值記號）。 */
    public static boolean looksNumeric(String raw) {
        String s = halfWidth(raw);
        return !s.isEmpty() && (SINGLE.matcher(s).matches() || isMissing(s) || read(s) != null);
    }

    /**
     * 解析單一數值；不是單一數值（含多個數值、文字）回傳 null。
     */
    public static BigDecimal parse(String raw) {
        String s = halfWidth(raw);
        if (!SINGLE.matcher(s).matches()) {
            return null;
        }
        String digits = s.replaceAll("[()\\s,]", "");
        try {
            return new BigDecimal(digits);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 把一格拆成恰好 k 個數值（引擎把 k 列併成一格時用）。以空白切成片段，列舉所有切成 k 段的方式，
     * 每段都須是合法的單一數值；恰好只有一種切法時才採用，否則回傳 null（有歧義就不猜）。
     *
     * <p>例：「11 580 11 635」k=2 只能切成「11 580」「11 635」；「888 844」k=2 切成「888」「844」。
     */
    public static List<BigDecimal> split(String raw, int k) {
        String s = halfWidth(raw);
        String[] parts = s.split("\\s+");
        if (k < 1 || parts.length < k) {
            return null;
        }
        List<List<BigDecimal>> solutions = new ArrayList<>();
        partition(parts, 0, k, new ArrayList<>(), solutions);
        return solutions.size() == 1 ? solutions.getFirst() : null;
    }

    private static void partition(String[] parts, int from, int k, List<BigDecimal> acc,
                                  List<List<BigDecimal>> out) {
        if (out.size() > 1) {
            return;
        }
        if (k == 0) {
            if (from == parts.length) {
                out.add(List.copyOf(acc));
            }
            return;
        }
        for (int end = from + 1; end <= parts.length - (k - 1); end++) {
            BigDecimal v = parse(String.join(" ", java.util.Arrays.copyOfRange(parts, from, end)));
            if (v != null) {
                acc.add(v);
                partition(parts, end, k - 1, acc, out);
                acc.removeLast();
            }
        }
    }

    /** 年份格式（西元 1900～2100 的四位數）。 */
    private static final Pattern WESTERN_YEAR = Pattern.compile("(?<!\\d)(19\\d{2}|20\\d{2}|2100)(?!\\d)");
    /** 民國年「69年」「114 年」。 */
    private static final Pattern ROC_YEAR = Pattern.compile("(?<!\\d)(\\d{2,3})\\s*年");
    /** 月份「10月」。 */
    private static final Pattern MONTH = Pattern.compile("(?<!\\d)(\\d{1,2})\\s*月");

    /**
     * 從標籤找期間：西元年優先，否則民國年＋1911；有月份時為 YYYY-MM。找不到回傳 null。
     */
    public static String period(String label) {
        String s = halfWidth(label);
        Integer year = null;
        Matcher w = WESTERN_YEAR.matcher(s);
        if (w.find()) {
            year = Integer.parseInt(w.group(1));
        } else {
            Matcher r = ROC_YEAR.matcher(s);
            if (r.find()) {
                year = Integer.parseInt(r.group(1)) + 1911;
            }
        }
        if (year == null) {
            return null;
        }
        Matcher m = MONTH.matcher(s);
        if (m.find()) {
            int month = Integer.parseInt(m.group(1));
            if (month >= 1 && month <= 12) {
                return "%d-%02d".formatted(year, month);
            }
        }
        return String.valueOf(year);
    }

    /**
     * 標籤中相異年份的個數（民國年換算成西元後去重），判斷引擎把多列併成一格：
     * 「113年 114年」「96年 2007 2008」「2023 １１３年」（2023 與 2024）皆為 2；「６９年 1980」為 1。
     */
    public static int yearCount(String label) {
        return distinctYears(label).size();
    }

    /** 標籤中的相異年份（西元），由小到大。 */
    public static java.util.List<Integer> distinctYears(String label) {
        String s = halfWidth(label);
        java.util.TreeSet<Integer> years = new java.util.TreeSet<>();
        Matcher r = ROC_YEAR.matcher(s);
        while (r.find()) {
            years.add(Integer.parseInt(r.group(1)) + 1911);
        }
        Matcher w = WESTERN_YEAR.matcher(s);
        while (w.find()) {
            years.add(Integer.parseInt(w.group(1)));
        }
        return java.util.List.copyOf(years);
    }

    /** 是否只是西元年份（年度標籤欄，例如時間序列表的「1980」）。 */
    public static boolean isYearOnly(String raw) {
        return halfWidth(raw).matches("(19|20)\\d{2}(\\s+(19|20)\\d{2})*");
    }
}
