package com.blueai.product;

import java.util.*;
import java.util.regex.Pattern;

/** A choice points to an earlier displayed SKU, never to an earlier price or mutable result order. */
final class ProductSelection {
    private ProductSelection() { }
    private static final Pattern PLURAL_CHOICE=Pattern.compile("(?:hai|2|ba|3|bon|4|nam|5|sau|6|nhung|cac|first\\s+(?:two|three)|two|three)\\s+(?:goi|cai|san pham|lua chon|options?|plans?|packages?)");
    private static final Pattern ORDINAL=Pattern.compile("(?:(?:goi|cai|lua chon|san pham)\\s*(?:(dau)(?:\\s+tien)?|(?:thu|so)?\\s*(mot|nhat|hai|ba|bon|tu|nam|sau|\\d{1,2}))|(?:(?<![a-z0-9])so\\s*(\\d{1,2})(?![a-z0-9.]))|(?:the\\s+)?(first|second|third|fourth|fifth|sixth|\\d{1,2}(?:st|nd|rd|th)?)\\s+(?:option|plan|package)|(?:option|plan|package)\\s*(?:number|no\\.?|#)?\\s*(\\d{1,2})|第\\s*([一二三四五六两兩\\d]{1,2})\\s*(?:个|個|款|种|種)?(?:套餐)?)");
    private static final Pattern LIST_ITEM=Pattern.compile("(?m)^- ([A-Za-z0-9][A-Za-z0-9 ._-]{0,159}) — ");
    static Integer ordinal(String text) {
        String normalized=ProductCatalogService.normalize(text);
        if(PLURAL_CHOICE.matcher(normalized).find())return null;
        var japanese=Pattern.compile("(?<![0-9])([1-9]\\d?|一|二|三|四|五|六)\\s*(?:番目|つ目|個目)").matcher(normalized);
        if(japanese.find())return ProductQuantities.number(japanese.group(1));
        var korean=Pattern.compile("(?<![\\p{IsHangul}\\d])(?:제\\s*)?([1-9]\\d?|첫|두|둘|세|셋|네|넷|다섯|여섯|일곱|여덟|아홉|열)\\s*(?:번째|번)(?![0-9])").matcher(normalized);
        if(korean.find())return ProductQuantities.number(korean.group(1));
        var match=ORDINAL.matcher(normalized);
        if(!match.find())return null;
        if(Pattern.compile("^\\s*(?:days?\\b|ngay\\b|tuan\\b|thang\\b|nguoi\\b|esims?\\b|sims?\\b|k\\b|vnd\\b|usd\\b|eur\\b|jpy\\b|krw\\b|dong\\b|天|日|gb\\b|mb\\b)").matcher(normalized.substring(match.end())).find())return null;
        String value=null;for(int i=1;i<=6;i++)if(match.group(i)!=null)value=match.group(i);
        if(value==null)return null;
        return switch(value){case "first","nhat","dau"->1;case "second"->2;case "third"->3;case "fourth","tu"->4;case "fifth"->5;case "sixth"->6;default->ProductQuantities.number(value.replaceFirst("(?:st|nd|rd|th)$",""));};
    }
    static List<String> displayedSkus(String content) {
        String normalized=ProductCatalogService.normalize(content);
        if(!normalized.contains("plans in the synchronized catalogue")&&!normalized.contains("cac goi trong ban danh muc da dong bo")&&!content.contains("已同步目录中的套餐")&&!normalized.contains("동기화된 상품 목록")&&!normalized.contains("同期済みの商品一覧"))return List.of();
        var rows=LIST_ITEM.matcher(content);List<String> skus=new ArrayList<>();
        while(rows.find()&&skus.size()<6)skus.add(rows.group(1));
        return List.copyOf(skus);
    }
}
