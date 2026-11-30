package com.blueai.product;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** A missing currency remains a pending field; it is never guessed or converted. */
final class ProductBudgetInput {
    private ProductBudgetInput() { }
    private static final Pattern MARKER=Pattern.compile("\\b(?:under|budget|maximum|max)\\b|duoi|toi da|ngan sach|预算|預算|低于|低於|不超过|不超過|예산(?:은|이|을)?|최대\\s*(?:금액|가격)?");
    private static final Pattern REMOVE=Pattern.compile("(?:no|without|remove|drop|cancel)\\s+(?:the\\s+)?(?:budget(?:\\s+limit)?|price limit)|unlimited budget|khong gioi han ngan sach|bo (?:gioi han )?ngan sach|不限预算|不限預算|不限制预算|不限制預算|取消预算(?:限制)?|取消預算(?:限制)?|예산\\s*(?:제한)?(?:은|이|을|는)?\\s*(?:없|취소|제거|빼)|예산에\\s*제한.*없");
    private static final Pattern VALUE=Pattern.compile("^(vnd|usd|eur|gbp|cny|jpy|krw|\\$|€|¥)?\\s*(\\d+(?:[.,]\\d+)*)(?:\\s*(k|nghin|ngan|trieu|million|만|천))?\\s*(vnd|usd|eur|gbp|cny|jpy|krw|dong|đ|dollars?)?(?:\\s*(?:please|nhe|a|thoi|谢谢|謝謝|이하|이내|미만|까지|으로|로|예요|이에요|입니다|찾아\\s*주세요|추천해\\s*주세요|알려\\s*주세요|부탁합니다|부탁드립니다))*[.!。 ]*$");
    private static final Pattern CLAUSE_VALUE=Pattern.compile(VALUE.pattern().replace("[.!。 ]*$","(?=$|[;，。]|,?\\s+(?:and|va|cho|for|with)\\b)"));
    private static final Pattern CURRENCY=Pattern.compile("^(?:(?:currency is|currency|tien te la|tien te|货币|貨幣|통화는|통화)\\s*[:：]?\\s*)?(vnd|usd|eur|gbp|cny|jpy|krw)(?:으로|로)?(?:\\s*(?:please|nhe|a|谢谢|謝謝|예요|이에요|입니다|해\\s*주세요))?[.!。 ]*$");
    private static String currencyWords(String text) {
        String value=text.replaceAll("베트남\\s*동","vnd").replaceAll("미국\\s*달러","usd")
                .replaceAll("(\\d+(?:[.,]\\d+)*)(\\s*(?:만|천)?\\s*)원","$1$2 krw");
        return value.replaceFirst("^원(?=[.!。 ]*$)","krw");
    }
    static final class State {
        BigDecimal amount;String currency;boolean pending;
        ProductCatalogService.Budget value(){return !pending&&amount!=null&&currency!=null ? new ProductCatalogService.Budget(amount,currency) : null;}
        boolean accepts(String text) {
            text=currencyWords(text);
            return MARKER.matcher(text).find()||REMOVE.matcher(text).find()
                    ||(pending||amount!=null)&&CURRENCY.matcher(text.strip()).matches()
                    ||pending&&VALUE.matcher(text.strip()).matches()
                    ||amount!=null&&Pattern.compile("^(?:increase|raise|change|tang|doi|改为|改為|提高).*").matcher(text).matches();
        }
        void apply(String text) {
            text=currencyWords(text);
            if(REMOVE.matcher(text).find()){amount=null;currency=null;pending=false;return;}
            var currencyOnly=CURRENCY.matcher(text.strip());
            if((pending||amount!=null)&&currencyOnly.matches()){currency=currencyOnly.group(1).toUpperCase(Locale.ROOT);pending=amount==null;return;}
            String value=text.strip();
            var marker=MARKER.matcher(value);
            if(marker.find())value=value.substring(marker.end()).replaceFirst("^\\s*(?:(?:la|is)\\b|[:：])?\\s*","");
            else if(amount!=null)value=value.replaceFirst("^(?:increase|raise|change|tang|doi|改为|改為|提高)\\s*(?:it\\s*)?(?:to|len|thanh)?\\s*","");
            var codeOnly=CURRENCY.matcher(value);
            if(codeOnly.matches()){currency=codeOnly.group(1).toUpperCase(Locale.ROOT);pending=amount==null;return;}
            // The amount/currency may be followed by another independent request clause.
            var matcher=VALUE.matcher(value);
            if(!matcher.matches()) {
                matcher=CLAUSE_VALUE.matcher(value);
                if(!matcher.find()){pending=true;return;}
            }
            String prefix=matcher.group(1),suffix=matcher.group(4);
            String code=suffix==null?prefix:suffix;
            if(code==null&&pending&&currency!=null)code=currency.toLowerCase(Locale.ROOT);
            if("dong".equals(code)||"đ".equals(code))code="vnd";
            try {
                String number=matcher.group(2);
                if(number.matches("\\d{1,3}(,\\d{3})+(\\.\\d{1,4})?"))number=number.replace(",","");
                else if(number.matches("\\d{1,3}(\\.\\d{3})+(,\\d{1,4})?"))number=number.replace(".","").replace(',','.');
                else number=number.replace(',','.');
                amount=new BigDecimal(number);
                String multiplier=matcher.group(3);
                if(multiplier!=null)amount=amount.multiply(BigDecimal.valueOf(Set.of("trieu","million").contains(multiplier)?1_000_000:"만".equals(multiplier)?10000:1000));
                if(amount.signum()<0||amount.precision()>30)throw new NumberFormatException();
            }catch(NumberFormatException invalid){amount=null;}
            currency=code!=null&&code.matches("vnd|usd|eur|gbp|cny|jpy|krw")&&(prefix==null||prefix.equals(code)) ? code.toUpperCase(Locale.ROOT) : null;
            pending=amount==null||currency==null;
        }
    }
}
