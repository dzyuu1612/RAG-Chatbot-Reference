package com.blueai.rag.chat.locale.languages;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Traditional Chinese (zh-TW / zh-HK) script heuristics and explicit switch helpers. */
public final class TraditionalChineseLanguage {
    // Strictly disjoint from SIMPLIFIED_CHARS; excludes shared Hanzi and Taiwan/HK-valid forms
    // (台, 着, 里, 后, 面, 系, 准, 干, 制, 表, 游, 没).
    public static final Set<Integer> TRADITIONAL_CHARS = codePoints(
            "萬與專業叢東絲丟兩嚴喪個豐臨為麗舉麼義烏樂喬習鄉書買亂爭虧亞產親億僅從倉儀們價眾優"
                    + "會傘偉傳傷倫偽體來偵側僑兒寫軍農凍淨創劇劑動務勝勞勢匯區醫華協單賣衛廠廳歷厲壓厭參雙發變"
                    + "號嘆聽啟員囉響問喚嗎園圓圖團圍國場壞塊堅報聲處備頭誇夾奧奪奮獎婦媽學實審寬寵寶對導尋將層"
                    + "屬島幣師帶幫廣庫應張彈歸當錄態懷愛戰戲擴掃換據擔擇數斷時暢條標檢樣樓樹橋檔歡氣測滿漢灣點"
                    + "熱無營燈燒煩猶獨獲現電畫異盤確碼離種稱穩節簡簽類紛級純納紙組經結統給維網線練編織繪總續繼"
                    + "纖聯職腦臉膠脈臘興舊艦艙蘇虛補裝規視覺覽觀計訂認討讓訓議記講許論設訪證評識詞譯試詩話該詳"
                    + "語誤說請諸調談誰課謝護讀負財貢貨責貴買費貼賀資賣賴贈贊贏趕車軌軟較載輕輔輪輸轉辦達違遙遠"
                    + "適選遷遺還邊郵這進連遲運過鄰錢錯鍵鎖鐵長門閃閉開間關際隨隱難靈靜風飛飲飯養館馬驅驗驚絡項"
                    + "銀歐韓"
                    + "臺麵係準製錶遊乾裡裏後餘於雲鬆闆穀醜衝採隻範薑複復週繫");

    public static final Set<Integer> SIMPLIFIED_CHARS = codePoints(
            "万与专业丛东丝丢两严丧个丰临为丽举么义乌乐乔习乡书买乱争亏亚产亲亿仅从仓仪们价众优"
                    + "会伞伟传伤伦伪体来侦侧侨儿写军农冻净创剧剂动务胜劳势汇区医华协单卖卫厂厅历厉压厌参双发变"
                    + "号叹听启员啰响问唤吗园圆图团围国场坏块坚报声处备头夸夹奥夺奋奖妇妈学实审宽宠宝对导寻将层"
                    + "属岛币师带帮广库应张弹归当录态怀爱战戏扩扫换据担择数断时畅条标检样楼树桥档欢气测满汉湾点"
                    + "热无营灯烧烦犹独获现电画异盘确码离种称稳节简签类纷级纯纳纸组经结统给维网线练编织绘总续继"
                    + "纤联职脑脸胶脉腊兴旧舰舱苏虚补装规视觉览观计订认讨让训议记讲许论设访证评识词译试诗话该详"
                    + "语误说请诸调谈谁课谢护读负财贡货责贵买费贴贺资卖赖赠赞赢赶车轨软较载轻辅轮输转办达违遥远"
                    + "适选迁遗还边邮这进连迟运过邻钱错键锁铁长门闪闭开间关际随隐难灵静风飞饮饭养馆马驱验惊络项"
                    + "银欧韩");

    private static final Set<String> GREETINGS = Set.of("早安", "午安", "晚安", "哈囉");
    private static final Pattern NEGATED_COMMAND = Pattern.compile(
            "(?:不要|請不要|请不要|別|别|勿|不用)|(?:^| )(?:not|don t|dont|do not|never|khong|dung|pas)(?: |$)");
    private static final Pattern EXPLICIT_TRADITIONAL_NAME = Pattern.compile(
            "(?:繁體中文|繁体中文|正體中文|正体中文|臺灣中文|台灣中文|台湾中文|香港中文)");
    private static final Pattern TRADITIONAL_ONLY_REQUEST = Pattern.compile(
            "^(?:繁體中文|正體中文|臺灣中文|台灣中文|香港中文)(?:\\s*(?:謝謝|谢谢|好嗎|好吗|嗎|吗|吧|呢|please))?[.!?？！。\\s]*$");
    private static final Pattern TRADITIONAL_COMMAND_ONLY = Pattern.compile(
            "^(?:請|请|麻煩|麻烦)?\\s*(?:用|使用|以|改用|切換到|切换到|換成|换成)\\s*(?:繁體中文|繁体中文|正體中文|正体中文|臺灣中文|台灣中文|台湾中文|香港中文|中文|漢語)"
                    + "(?:\\s*(?:回答|回覆|回复|解釋|解释|繼續|继续|交流|溝通|沟通))?(?:[,，\\s]*(?:謝謝|谢谢|好嗎|好吗|嗎|吗|吧))?[.!?？！。\\s]*$");
    private static final Pattern TRADITIONAL_COMMAND_PREFIX = Pattern.compile(
            "^(?:請|请|麻煩|麻烦)?\\s*(?:用|使用|以|改用|切換到|切换到|換成|换成)\\s*(?:繁體中文|繁体中文|正體中文|正体中文|臺灣中文|台灣中文|台湾中文|香港中文|中文|漢語)"
                    + "(?:\\s*(?:回答|回覆|回复|解釋|解释|繼續|继续|交流|溝通|沟通))?");
    private static final Pattern LATIN_ONLY_COMMAND = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? traditional chinese(?: (?:please|thanks))?$"
                    + "|(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng (?:trung|hoa) phon the(?: (?:please|nhe|nha|giup minh))?$"
                    + "|(?:traditional chinese(?: (?:please|thanks))?|tieng (?:trung|hoa) phon the(?: (?:please|nhe|nha|giup minh))?)$");
    private static final Pattern LATIN_PREFIX_COMMAND = Pattern.compile(
            "(?:(?:can|could|would) you )?(?:please )?(?:answer|reply|respond|explain|speak|continue|write|switch)(?: to me| me)?(?: back)?(?: to| in| using)? traditional chinese\\b"
                    + "|(?:(?:vui long|lam on|hay|xin) )*(?:tra loi|giai thich|noi|viet|chuyen sang|dung|su dung)(?: bang)? tieng (?:trung|hoa) phon the\\b");

    private TraditionalChineseLanguage() { }

    private static Set<Integer> codePoints(String chars) {
        return Set.copyOf(chars.codePoints().boxed().toList());
    }

    public static boolean hasTraditionalChars(String text) {
        return text != null && text.codePoints().anyMatch(TRADITIONAL_CHARS::contains);
    }

    public static boolean hasSimplifiedChars(String text) {
        return text != null && text.codePoints().anyMatch(SIMPLIFIED_CHARS::contains);
    }

    public static boolean isTraditionalChinese(String text) {
        if (text == null || text.isBlank()) return false;
        long tc = text.codePoints().filter(TRADITIONAL_CHARS::contains).count();
        long sc = text.codePoints().filter(SIMPLIFIED_CHARS::contains).count();
        return tc > 0 && (sc == 0 || (tc > sc && tc >= 2));
    }

    public static boolean hasSimplifiedLeak(String text) {
        if (text == null || text.isBlank()) return false;
        long tc = text.codePoints().filter(TRADITIONAL_CHARS::contains).count();
        long sc = text.codePoints().filter(SIMPLIFIED_CHARS::contains).count();
        return sc >= 2 || (sc == 1 && tc == 0);
    }

    public static boolean isGreeting(String normalized) {
        return normalized != null && GREETINGS.contains(normalized);
    }

    public static String request(String raw, String normalized) {
        if (raw == null) return null;
        String trimmed = Normalizer.normalize(raw, Normalizer.Form.NFKC).strip();
        if (NEGATED_COMMAND.matcher(trimmed.toLowerCase(Locale.ROOT)).find()
                || (normalized != null && NEGATED_COMMAND.matcher(normalized).find())) {
            return null;
        }
        if (normalized != null && LATIN_ONLY_COMMAND.matcher(normalized).matches()) {
            return "zh-TW";
        }
        if (TRADITIONAL_ONLY_REQUEST.matcher(trimmed).matches()) {
            return "zh-TW";
        }
        if (TRADITIONAL_COMMAND_ONLY.matcher(trimmed).matches() && isExplicitOrTraditionalChineseClause(trimmed)) {
            return "zh-TW";
        }
        return null;
    }

    public static String requestedLanguage(String clause, String command) {
        if (clause == null) return null;
        String trimmed = Normalizer.normalize(clause, Normalizer.Form.NFKC).strip();
        if (NEGATED_COMMAND.matcher(trimmed.toLowerCase(Locale.ROOT)).find()
                || (command != null && NEGATED_COMMAND.matcher(command).find())) {
            return null;
        }
        String exact = request(trimmed, command);
        if (exact != null) return exact;
        if (command != null && LATIN_PREFIX_COMMAND.matcher(command).lookingAt()) {
            return "zh-TW";
        }
        if (TRADITIONAL_COMMAND_PREFIX.matcher(trimmed).lookingAt() && isExplicitOrTraditionalChineseClause(trimmed)) {
            return "zh-TW";
        }
        return null;
    }

    private static boolean isExplicitOrTraditionalChineseClause(String clause) {
        if (clause.contains("簡體") || clause.contains("简体")) return false;
        return EXPLICIT_TRADITIONAL_NAME.matcher(clause).find()
                || (hasTraditionalChars(clause) && !hasSimplifiedChars(clause));
    }
}
