package com.blueai.product;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Bounded Japanese input adapters feeding the shared constraints; never translate supplier facts. */
final class JapaneseSalesInput {
    private JapaneseSalesInput() { }
    private static final Pattern COUNT = Pattern.compile("(?<![零〇一二三四五六七八九十百千万億兆])[零〇一二三四五六七八九十百千]+(?=\\s*(?:日間?|週間?|か月|ヶ月|カ月|人|名|枚|番目|つ目|泊|gb|mb))");
    private static final Pattern MONEY = Pattern.compile("(?<![a-z0-9.])(\\d+(?:[.,]\\d+)?)\\s*(万|千|百)(?=\\s*(?:vnd|usd|eur|gbp|cny|jpy|krw|円|ドン|ドル|[以内以下まで]))");

    static String quantities(String input) {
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

    static String money(String input) {
        String value=ProductCatalogService.normalize(input);
        var matcher=MONEY.matcher(value);StringBuilder result=new StringBuilder();
        while(matcher.find()) {
            String raw=matcher.group(1);
            // A decimal comma or grouped number is deliberately not guessed here.
            if(raw.contains(",")) {matcher.appendReplacement(result,java.util.regex.Matcher.quoteReplacement(matcher.group()));continue;}
            BigDecimal scale=BigDecimal.valueOf(switch(matcher.group(2)){case "万"->10000;case "千"->1000;default->100;});
            matcher.appendReplacement(result,new BigDecimal(raw).multiply(scale).stripTrailingZeros().toPlainString());
        }
        matcher.appendTail(result);
        return result.toString().replaceAll("(\\d)\\s*円", "$1 jpy")
                .replaceAll("ベトナムドン|ベトナム・ドン", "vnd")
                .replaceAll("米ドル|アメリカドル", "usd")
                .replaceAll("(?<=\\d)\\s*ドン", " vnd");
    }

    static String destinationText(String input) {
        // Mask language names with spaces to retain original offsets for exclusions.
        // Japanese/Korean/Chinese language requests are not country requirements.
        var matcher=Pattern.compile("日本語|韓国語|中国語|ベトナム語|英語|한국어|중국어|일본어|베트남어").matcher(input);
        return matcher.replaceAll(m->" ".repeat(m.group().length()));
    }
}
