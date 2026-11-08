package io.docrefinery.pipeline.retrieval;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 圖譜路線的確定性規則（不呼叫模型）：
 * <ul>
 *   <li>比對：問題中出現的地區（節點名稱）與年度（西元，或民國「112年」）。</li>
 *   <li>觸發：同一種節點比對到兩個以上（例如兩個縣市、兩個年度），或有比較字眼（比較、各縣市、各年度…）且至少一個節點。</li>
 *   <li>挑選：各節點相連的文件輪流挑，每個地區、年度都有代表，不會被向量檢索的前幾名集中在同一個地區。</li>
 * </ul>
 */
public final class GraphCoverage {

    /** 比較字眼。 */
    static final Pattern COMPARE = Pattern.compile("比較|各縣市|各地區|各區域|各年|歷年|差異|相比|對照|排名");
    private static final Pattern ROC_YEAR = Pattern.compile("(?<!\\d)(\\d{2,3})\\s*年");

    private GraphCoverage() {
    }

    /** 圖譜節點的參照。 */
    public record NodeRef(UUID id, String kind, String key, String label) {
    }

    /** 問題比對到的地區與年度節點（依輸入順序）。 */
    public static List<NodeRef> match(String question, List<NodeRef> nodes) {
        Set<String> rocYears = new java.util.HashSet<>();
        var m = ROC_YEAR.matcher(question);
        while (m.find()) {
            rocYears.add(String.valueOf(Integer.parseInt(m.group(1)) + 1911));
        }
        List<NodeRef> out = new ArrayList<>();
        for (NodeRef n : nodes) {
            boolean hit = switch (n.kind()) {
                case "REGION" -> question.contains(n.key());
                case "PERIOD" -> question.contains(n.key()) || rocYears.contains(n.key());
                default -> false;
            };
            if (hit) {
                out.add(n);
            }
        }
        return out;
    }

    /** 是否走圖譜路線。 */
    public static boolean triggered(String question, List<NodeRef> matched) {
        long regions = matched.stream().filter(n -> n.kind().equals("REGION")).count();
        long periods = matched.stream().filter(n -> n.kind().equals("PERIOD")).count();
        return regions >= 2 || periods >= 2 || (!matched.isEmpty() && COMPARE.matcher(question).find());
    }

    /**
     * 各節點的候選輪流挑選（第一輪每個節點各取第一個，依此類推），重複的只取一次，最多 cap 個。
     */
    public static <T> List<T> roundRobin(List<List<T>> perNode, int cap) {
        Set<T> out = new LinkedHashSet<>();
        int round = 0;
        boolean more = true;
        while (out.size() < cap && more) {
            more = false;
            for (List<T> list : perNode) {
                if (round < list.size()) {
                    more = true;
                    out.add(list.get(round));
                    if (out.size() >= cap) {
                        break;
                    }
                }
            }
            round++;
        }
        return List.copyOf(out);
    }
}
