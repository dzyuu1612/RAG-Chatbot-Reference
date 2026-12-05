package com.blueai.studio.dto;

import java.util.regex.Pattern;
import java.util.ArrayList;
import org.springframework.web.util.HtmlUtils;

/** Chat presentation shared by web, preview, widget and messaging integrations. */
public final class PublicAnswerText {
    private static final Pattern SOURCES = Pattern.compile(
            "(?i)[ \\t]*(?:\\*\\*|__)?\\[[ \\t]*S\\d+(?:[ \\t]*[,;][ \\t]*(?:S)?\\d+)*[ \\t]*](?:\\*\\*|__)?");
    private static final Pattern SOURCE_MARKER = Pattern.compile(
            "(?i)\\[\\h*S\\d+(?:\\h*[,;]\\h*S?\\d+)*\\h*]");
    private static final Pattern SOURCE_FILENAME = Pattern.compile(
            "(?iu)(?:^|[\\h\"'`(\\[\\-*,:;：/\\\\])[\\p{L}\\p{N}_.-]+\\.(?:pdf|docx|md|txt|csv)(?=$|[^\\p{L}\\p{N}_])");
    private static final String SOURCE_HEADING_KEYWORDS =
            "(?:nguồn\\s+tham\\s+khảo|tài\\s+liệu\\s+tham\\s+khảo|sources?|references?|références?"
                    + "|fuentes?|referencias?|fontes?|referências?|quellen?(?:angaben?)?|referenzen?"
                    + "|fonti|fonte|riferimenti|riferimento|источники?|ссылки"
                    + "|参考资料|引用来源|参考来源|參考資料|引用來源|參考來源|出典|参考|參考|참고\\s*자료"
                    + "|แหล่งอ้างอิง|แหล่งข้อมูล|เอกสารอ้างอิง|อ้างอิง"
                    + "|संदर्भ|स्रोत"
                    + "|ແຫຼ່ງອ້າງອີງ|ແຫຼ່ງຂໍ້ມູນ|ເອກະສານອ້າງອີງ|ອ້າງອີງ"
                    + "|ប្រភព(?:យោង|ឯកសារ)?|ឯកសារយោង|យោង"
                    + "|المصادر|مصادر|المراجع|مراجع)";
    private static final Pattern SOURCE_HEADING = Pattern.compile(
            "(?iu)^\\h*(?:>{1,3}\\h*)?(?:#{1,6}\\h*)?(?:[-*+]\\h+|\\d+[.)]\\h+)?(?:[*_`]{1,3})?"
                    + SOURCE_HEADING_KEYWORDS
                    + "(?:\\h*[*_`]{1,3})?\\h*[:：]?(?:\\h*[*_`]{1,3})?\\h*$");
    private static final Pattern SOURCE_HEADING_INLINE = Pattern.compile(
            "(?iu)^\\h*(?:>{1,3}\\h*)?(?:#{1,6}\\h*)?(?:[-*+]\\h+|\\d+[.)]\\h+)?(?:[*_`]{1,3})?"
                    + SOURCE_HEADING_KEYWORDS
                    + "(?:\\h*[*_`]{1,3})?\\h*[:：]\\h*(.+)$");
    private PublicAnswerText() {}

    public static String toPlainText(String text) {
        if (text == null || text.isEmpty()) return text;
        String value = text.replace("\r\n", "\n").replace('\r', '\n');
        for (int i = 0; i < 4; i++) {
            String decoded = HtmlUtils.htmlUnescape(value).replace("&apos;", "'");
            if (decoded.equals(value)) break;
            value = decoded;
        }
        value = value.replaceAll("(?is)<(script|style)\\b[^>]*>.*?</\\1\\s*>", "")
                .replaceAll("(?i)<((?:https?://|mailto:)[^<>\\s]+)>", "$1")
                .replaceAll("(?i)<br\\s*/?>|</(?:p|div|li|h[1-6]|tr|blockquote)\\s*>", "\n")
                .replaceAll("(?i)<li(?:\\s[^<>]*)?>", "- ")
                .replaceAll("</?[A-Za-z][A-Za-z0-9]*(?:\\s[^<>]*|\\s*/?)>", "")
                .replaceAll("(?m)^\\h*(?:`{3,}|~{3,})[^\\n]*$", "")
                .replaceAll("(?m)^\\h{0,3}#{1,6}\\h+", "")
                .replaceAll("(?m)^\\h*>\\h?", "")
                .replaceAll("(?m)^\\h*(?:[-*_]\\h*){3,}$", "");
        value = stripSourceAppendix(value);
        value = value.replaceAll("(?i)\\[\\h*S\\d+(?:\\h*[,;]\\h*S?\\d+)*\\h*]\\([^\\n)]*\\)", "");
        value = withoutSources(value);
        value = value.replaceAll("!?\\[([^]\\n]+)]\\(([^)\\n]+)\\)", "$1 ($2)");
        value = plainTables(value);
        // Match paired formatting only: keep SKU underscores, prices, URLs and arithmetic intact.
        for (int i = 0; i < 3; i++) {
            value = value.replaceAll("(\\*\\*|__)(?=\\S)(.+?)(?<=\\S)\\1", "$2")
                    .replaceAll("(?<![\\p{L}\\p{N}_])([*_])(?=\\S)(.+?)(?<=\\S)\\1(?![\\p{L}\\p{N}_])", "$2");
        }
        return value.replaceAll("`+([^`\\n]+)`+", "$1")
                .replaceAll("~~([^~\\n]+)~~", "$1")
                .replaceAll("(?m)^(\\h*)[*+]\\h+", "$1- ")
                .replace('\u00a0', ' ')
                .replaceAll("[ \\t]+([,.;:!?،؛؟])", "$1")
                .replaceAll("(?m)[ \\t]+$", "")
                .replaceAll("\\n{3,}", "\n\n").strip();
    }

    private static String plainTables(String text) {
        String[] lines = text.split("\n", -1);
        var output = new ArrayList<String>();
        for (int i = 0; i < lines.length; i++) {
            if (i + 1 < lines.length && lines[i].contains("|")
                    && lines[i + 1].matches("\\h*\\|?\\h*:?-{3,}:?\\h*(?:\\|\\h*:?-{3,}:?\\h*)+\\|?\\h*")) {
                String[] headers = tableCells(lines[i]);
                i += 2;
                for (; i < lines.length && lines[i].contains("|") && !lines[i].isBlank(); i++) {
                    String[] cells = tableCells(lines[i]);
                    var fields = new ArrayList<String>();
                    for (int c = 0; c < cells.length; c++)
                        fields.add((c < headers.length ? headers[c].strip() + ": " : "") + cells[c].strip());
                    output.add(String.join("; ", fields));
                }
                i--;
            } else output.add(lines[i]);
        }
        return String.join("\n", output);
    }

    private static String[] tableCells(String line) {
        return line.strip().replaceAll("^\\||\\|$", "").split("\\|", -1);
    }

    public static String stripSourceAppendix(String text) {
        if (text == null || text.isEmpty()) return text;
        String[] lines = text.split("\n", -1);
        var output = new ArrayList<String>(lines.length);
        boolean strippedAny = false;
        int i = 0;
        while (i < lines.length) {
            String line = stripTrailingCarriageReturn(lines[i]);
            if (isSourceHeading(line)) {
                strippedAny = true;
                i++;
                while (i < lines.length) {
                    String next = stripTrailingCarriageReturn(lines[i]);
                    if (next.isBlank()) {
                        int peek = i + 1;
                        while (peek < lines.length && stripTrailingCarriageReturn(lines[peek]).isBlank()) {
                            peek++;
                        }
                        if (peek >= lines.length) {
                            i = peek;
                            break;
                        }
                        if (isSourceEntryLine(stripTrailingCarriageReturn(lines[peek]))) {
                            i = peek;
                            continue;
                        }
                        break;
                    }
                    if (isSourceEntryLine(next)) {
                        i++;
                        continue;
                    }
                    break;
                }
                if (i < lines.length && stripTrailingCarriageReturn(lines[i]).isBlank()
                        && (output.isEmpty() || output.getLast().isBlank())) {
                    i++;
                }
                continue;
            }
            if (!(strippedAny && line.isBlank() && !output.isEmpty() && output.getLast().isBlank())) {
                output.add(lines[i]);
            }
            i++;
        }
        if (strippedAny) {
            while (!output.isEmpty() && stripTrailingCarriageReturn(output.getLast()).isBlank()) {
                output.removeLast();
            }
        }
        return String.join("\n", output);
    }

    private static String stripTrailingCarriageReturn(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    private static boolean isSourceHeading(String line) {
        if (SOURCE_HEADING.matcher(line).matches()) return true;
        var inline = SOURCE_HEADING_INLINE.matcher(line);
        return inline.matches() && isSourceEntryLine(inline.group(1));
    }

    private static boolean isSourceEntryLine(String line) {
        return SOURCE_MARKER.matcher(line).find() || SOURCE_FILENAME.matcher(line).find();
    }

    public static String withoutSources(String text) {
        if (text == null || text.isEmpty()) return text;
        String value = stripSourceAppendix(text);
        if (!SOURCES.matcher(value).find()) return value;
        return SOURCES.matcher(value).replaceAll("")
                .replaceAll("[ \\t]+([,.;:!?،؛؟])", "$1")
                .replaceAll("(?m)[ \\t]+$", "").strip();
    }
}
