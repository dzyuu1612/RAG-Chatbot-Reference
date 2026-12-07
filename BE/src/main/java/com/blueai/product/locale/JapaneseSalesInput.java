package com.blueai.product.locale;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductQuantities;
import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Bounded Japanese input adapters feeding the shared constraints; never translate supplier facts. */
public final class JapaneseSalesInput {
    private JapaneseSalesInput() { }
    private static final Pattern COUNT = Pattern.compile("(?<![零〇一二三四五六七八九十百千万億兆])[零〇一二三四五六七八九十百千]+(?=\\s*(?:日間?|週間?|か月|ヶ月|カ月|人|名|枚|番目|つ目|泊|gb|mb))");
    private static final String MONEY_END="(?=\\s*(?:vnd|usd|eur|gbp|cny|jpy|krw|円|ドン|ドル|以内|以下|まで))";
    public static final String UNCONFIRMED_MONEY="__blueai_unconfirmed_japanese_money__";
    private static final String MONEY_CHARS="0-9.,零〇一二三四五六七八九十百千万億兆\\s";
    private static final Pattern MONEY_EXPRESSION=Pattern.compile("(?<![a-z0-9.零〇一二三四五六七八九十百千万億兆])(?=[0-9零〇一二三四五六七八九十])(?=["+MONEY_CHARS+"]*[百千万億兆])["+MONEY_CHARS+"]+"+MONEY_END);
    private static final Pattern COMPOSITE_MONEY=Pattern.compile("(?=\\d+(?:万|千|百))(?:(\\d+)万)?(?:(\\d+)千)?(?:(\\d+)百)?(\\d+)?");
    private static final Pattern DECIMAL_MONEY=Pattern.compile("(\\d+\\.\\d+)(万|千|百)");

    public static String quantities(String input) {
        var matcher=COUNT.matcher(input);StringBuilder result=new StringBuilder();
        while(matcher.find()) {
            String count=matcher.group();
            Integer number;
            if(count.matches("[零〇一二三四五六七八九]+")) {
                // Zero has two spellings; the nonzero digit indices start at two.
                StringBuilder exact=new StringBuilder();
                for(char cp:count.toCharArray())exact.append(cp=='零'||cp=='〇'?0:"一二三四五六七八九".indexOf(cp)+1);
                number=exact.length()<=4?Integer.valueOf(exact.toString()):null;
                if(number!=null&&number>3650)number=null;
            } else number=ProductQuantities.number(count);
            matcher.appendReplacement(result,number==null?matcher.group():number.toString());
        }
        matcher.appendTail(result);
        return result.toString().replaceAll("(\\d+)\\s*週間", "$1 weeks")
                .replaceAll("(\\d+)\\s*週(?![末間])", "$1 weeks");
    }

    public static String money(String input) {
        String value=ProductCatalogService.normalize(input);
        // Expand the entire ordered expression before individual scales. Never turn
        // 12万5千 into only 5,000 or accept a malformed lower-order place as a price.
        var expression=MONEY_EXPRESSION.matcher(value);StringBuilder expanded=new StringBuilder();
        while(expression.find()) {
            String raw=expression.group().replaceAll("\\s+","");var composite=COMPOSITE_MONEY.matcher(raw);
            BigDecimal total=BigDecimal.ZERO;int lastScale=0;boolean valid=true;
            int[] scales={10000,1000,100,1};
            if(composite.matches()) {
                for(int i=1;i<=4;i++)if(composite.group(i)!=null) {
                    BigDecimal part=new BigDecimal(composite.group(i));
                    int bound=i==4?lastScale:lastScale>0?10:0;
                    if(part.precision()>30 || bound>0&&part.compareTo(BigDecimal.valueOf(bound))>=0)valid=false;
                    total=total.add(part.multiply(BigDecimal.valueOf(scales[i-1])));lastScale=scales[i-1];
                }
            } else {
                var decimal=DECIMAL_MONEY.matcher(raw);
                if(decimal.matches())total=new BigDecimal(decimal.group(1)).multiply(BigDecimal.valueOf(switch(decimal.group(2)){case "万"->10000;case "千"->1000;default->100;}));
                else valid=false;
            }
            expression.appendReplacement(expanded,java.util.regex.Matcher.quoteReplacement(valid?total.stripTrailingZeros().toPlainString():UNCONFIRMED_MONEY));
        }
        expression.appendTail(expanded);
        return expanded.toString().replaceAll("(\\d)\\s*円", "$1 jpy")
                .replaceAll("ベトナムドン|ベトナム・ドン", "vnd")
                .replaceAll("米ドル|アメリカドル", "usd")
                .replaceAll("(?<=\\d)\\s*ドン", " vnd");
    }

    public static String destinationText(String input) {
        // Mask language names with spaces to retain original offsets for exclusions.
        // Japanese/Korean/Chinese language requests are not country requirements.
        var matcher=Pattern.compile("日本語|韓国語|中国語|ベトナム語|英語|한국어|중국어|일본어|베트남어").matcher(input);
        return matcher.replaceAll(m->" ".repeat(m.group().length()));
    }
}
