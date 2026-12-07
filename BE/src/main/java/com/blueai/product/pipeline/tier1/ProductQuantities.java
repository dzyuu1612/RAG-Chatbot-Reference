package com.blueai.product.pipeline.tier1;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.FrenchSalesInput;
import com.blueai.product.locale.GermanSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.ItalianSalesInput;
import com.blueai.product.locale.JapaneseSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.KoreanNumbers;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.PortugueseSalesInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.SpanishSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import java.util.*;
import java.util.regex.Pattern;

/** Bounded number-word normalization, only adjacent to a quantity unit. */
public final class ProductQuantities {
    private ProductQuantities() { }
    private static final Map<String,Integer> EN = words(
            "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen",0);
    private static final Map<String,Integer> TENS = Map.of("twenty",20,"thirty",30,"forty",40,"fifty",50,"sixty",60,"seventy",70,"eighty",80,"ninety",90);
    private static final Map<String,Integer> VI = Map.ofEntries(Map.entry("khong",0),Map.entry("mot",1),Map.entry("hai",2),Map.entry("ba",3),Map.entry("bon",4),Map.entry("tu",4),Map.entry("nam",5),Map.entry("lam",5),Map.entry("sau",6),Map.entry("bay",7),Map.entry("tam",8),Map.entry("chin",9));
    private static final String EN_WORDS = String.join("|",EN.keySet())+"|"+String.join("|",TENS.keySet())+"|hundred|thousand|and|a|an";
    private static final String VI_WORDS = String.join("|",VI.keySet())+"|muoi|tram|nghin|ngan|linh|le";
    private static final Pattern WORD_QUANTITY = Pattern.compile("((?<![a-z])(?:(?:"+EN_WORDS+"|"+VI_WORDS+")(?:[ -]+(?:(?:"+EN_WORDS+"|"+VI_WORDS+")))*)|[零〇一二三四五六七八九十百千两兩]+)(?=\\s*(?:calendar\\s+)?(?:days?\\b|weeks?\\b|months?\\b|ngay\\b|tuan\\b|thang\\b|gb\\b|mb\\b|(?:个|個)?(?:天|日|周|週|星期|月)))");

    public static String normalize(String text) {
        // Preserve this grammatical distinction before accent folding; bare "tu ngay" is ambiguous too.
        // Preserve Vietnamese dong suffix ("đ"/"₫") so "500đ" never folds to "500d" duration shorthand.
        String source=text
                .replaceAll("(?iu)(\\d(?:\\s*(?:k|nghìn|nghin|ngàn|ngan|triệu|trieu))?)\\s*[đ₫](?!\\p{L})","$1 vnd")
                .replaceAll("(?iu)\\btừ\\s+ngày\\b"," từ_ngày ");
        String normalized=ProductCatalogService.normalize(source);
        normalized=ArabicSalesInput.durations(KhmerSalesInput.durations(LaoSalesInput.durations(HindiSalesInput.durations(
                JapaneseSalesInput.quantities(KoreanNumbers.normalize(RussianSalesInput.durations(FrenchSalesInput.durations(SpanishSalesInput.durations(PortugueseSalesInput.durations(GermanSalesInput.durations(ItalianSalesInput.durations(ThaiSalesInput.durations(normalized)))))))))))));
        normalized=foldRemainingNativeDigits(normalized);
        var matcher=WORD_QUANTITY.matcher(normalized);
        StringBuilder result=new StringBuilder();
        while(matcher.find()) {
            Integer value=number(matcher.group());
            matcher.appendReplacement(result,value==null ? java.util.regex.Matcher.quoteReplacement(matcher.group()) : value.toString());
        }
        matcher.appendTail(result);
        return result.toString();
    }
    public static String foldRemainingNativeDigits(String text) {
        if (text == null || text.isEmpty()) return text;
        boolean hi = com.blueai.rag.chat.service.ReplyLanguages.hindiEnabled();
        boolean lo = com.blueai.rag.chat.service.ReplyLanguages.laoEnabled();
        boolean km = com.blueai.rag.chat.service.ReplyLanguages.khmerEnabled();
        boolean ar = com.blueai.rag.chat.service.ReplyLanguages.arabicEnabled();
        if (!hi && !lo && !km && !ar) return text;
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (hi && ch >= '\u0966' && ch <= '\u096F') out.append((char) ('0' + ch - '\u0966'));
            else if (lo && ch >= '\u0ED0' && ch <= '\u0ED9') out.append((char) ('0' + ch - '\u0ED0'));
            else if (km && ch >= '\u17E0' && ch <= '\u17E9') out.append((char) ('0' + ch - '\u17E0'));
            else if (ar && ch >= '\u0660' && ch <= '\u0669') out.append((char) ('0' + ch - '\u0660'));
            else if (ar && ch >= '\u06F0' && ch <= '\u06F9') out.append((char) ('0' + ch - '\u06F0'));
            else out.append(ch);
        }
        return out.toString();
    }
    public static boolean ambiguousDuration(String text) {
        if(HindiSalesInput.ambiguousDuration(text)||LaoSalesInput.ambiguousDuration(text)
                ||KhmerSalesInput.ambiguousDuration(text)||ArabicSalesInput.ambiguousDuration(text))return true;
        if(Pattern.compile("\\d+泊\\s*\\d+日|\\d+\\s*(?:日|weeks)?\\s*(?:から|〜|～|または)\\s*\\d+\\s*(?:日|weeks)|(?:日|weeks)半|半日").matcher(text).find())return true;
        String unit="(?:days?\\b|weeks?\\b|months?\\b|ngay\\b|tuan\\b|天|日|周|週|星期|일|주)";
        String words="(?:"+EN_WORDS+"|"+VI_WORDS+")";
        return Pattern.compile("(?<![a-z0-9])(?:\\d+|"+words+"(?:[ -]+"+words+")*)\\s*(?:\\b(?:or|to|hoac|den)\\b|至|到|或|[-~–])\\s*\\d+\\s*"+unit).matcher(text).find()
                ||Pattern.compile("(?:half|nua|半)\\s*(?:a\\s+)?"+unit+"|"+unit+"\\s*(?:(?:and|va)\\s*(?:a\\s*)?)?(?:half|nua|半|반)").matcher(text).find()
                ||Pattern.compile("(?:several|half a)\\s+"+unit+"|"+unit+"\\s+and a half|(?:लगभग|करीब|तकरीबन|ປະມານ|ລາວໆ|ប្រហែល|ប្រមាណ(?:ជា)?|حوالي|تقريبا)\\s*\\d+\\s*"+unit).matcher(text).find()
                ||Pattern.compile("\\d+\\s*(?:일|주)?\\s*(?:에서|부터|또는|혹은|~|〜|-)\\s*\\d+\\s*(?:일|주)").matcher(text).find();
    }
    public static Integer number(String text) {
        String normalized=ProductCatalogService.normalize(text).strip();
        if(normalized.matches("\\d{1,4}"))return Integer.parseInt(normalized);
        Integer korean=KoreanNumbers.number(normalized);if(korean!=null)return korean;
        if(normalized.matches("[零〇一二三四五六七八九十百千两兩]+"))return chinese(normalized);
        String[] words=normalized.split("[ -]+");
        int total=0,current=0;boolean found=false;
        for(String word:words) {
            Integer digit=EN.get(word);
            if(digit==null)digit=TENS.get(word);
            if(digit==null)digit=VI.get(word);
            if(digit!=null){current+=digit;found=true;}
            else if(word.equals("a")||word.equals("an")){current+=1;found=true;}
            else if(word.equals("muoi")){current=current==0?10:current*10;found=true;}
            else if(word.equals("hundred")||word.equals("tram")){current=Math.max(1,current)*100;found=true;}
            else if(word.equals("thousand")||word.equals("nghin")||word.equals("ngan")){total+=Math.max(1,current)*1000;current=0;found=true;}
            else if(!Set.of("and","linh","le").contains(word))return null;
        }
        int value=total+current;
        return found && value<=3650 ? value : null;
    }
    private static Integer chinese(String text) {
        int total=0,digit=0;
        for(char ch:text.toCharArray()) {
            int unit=switch(ch){case '十'->10;case '百'->100;case '千'->1000;default->0;};
            if(unit>0){total+=Math.max(1,digit)*unit;digit=0;}
            else digit=switch(ch){case '一'->1;case '二','两','兩'->2;case '三'->3;case '四'->4;case '五'->5;case '六'->6;case '七'->7;case '八'->8;case '九'->9;default->0;};
        }
        return total+digit<=3650 ? total+digit : null;
    }
    private static Map<String,Integer> words(String values,int start) {
        Map<String,Integer> result=new HashMap<>();
        for(String value:values.split(" "))result.put(value,start++);
        return Map.copyOf(result);
    }
}
