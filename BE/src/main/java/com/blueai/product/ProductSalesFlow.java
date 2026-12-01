package com.blueai.product;

import jakarta.validation.constraints.*;
import java.util.regex.Pattern;

/** Conversation control only; never prices or model-generated product facts. */
public record ProductSalesFlow(Mode mode, Slot awaiting,
        @jakarta.validation.constraints.Pattern(regexp="[A-Z]{2}") String candidateCountry,
        @Min(0) @Max(100) int page, boolean hasMore) {
    public enum Mode { ADVICE, BROWSE, AVAILABILITY }
    public enum Slot { NONE, COUNTRY, DAYS, CONFIRM_COUNTRY }
    public ProductSalesFlow {
        mode=mode==null?Mode.ADVICE:mode;
        awaiting=awaiting==null?Slot.NONE:awaiting;
        if(page<0||page>100||candidateCountry!=null&&!candidateCountry.matches("[A-Z]{2}"))
            throw new IllegalArgumentException("Invalid sales flow");
    }
    static ProductSalesFlow advice(){return new ProductSalesFlow(Mode.ADVICE,Slot.NONE,null,0,false);}
    ProductSalesFlow mode(Mode value){return new ProductSalesFlow(value,awaiting,candidateCountry,0,false);}
    ProductSalesFlow awaiting(Slot value){return new ProductSalesFlow(mode,value,candidateCountry,page,hasMore);}
    ProductSalesFlow candidate(String value){return new ProductSalesFlow(mode,awaiting,value,page,hasMore);}
    ProductSalesFlow page(int value){return new ProductSalesFlow(mode,awaiting,candidateCountry,value,false);}
    ProductSalesFlow more(boolean value){return new ProductSalesFlow(mode,awaiting,candidateCountry,page,value);}

    static boolean browse(String text){return Pattern.compile("xem.*(?:tat ca|toan bo|danh muc)|(?:tat ca|toan bo).*(?:goi|san pham)|(?:show|list|view).*\\ball\\b|browse.*(?:catalog|plans|packages)|(?:全部|所有).*(?:套餐|产品|產品)|(?:套餐|产品|產品).*(?:全部|所有)|(?:전체|모든).*(?:요금제|상품|목록)|(?:すべて|全て|全).*(?:プラン|商品|一覧)|(?:カタログ).*(?:見せ|表示)").matcher(text).find();}
    static boolean next(String text){return Pattern.compile("^(?:xem )?(?:tiep|tiep theo|trang tiep|xem them)|^(?:next(?: page)?|show more|more plans|more packages)|^(?:下一页|下一頁|更多套餐|继续|繼續)|^(?:다음|더 보기)|^(?:次のページ|次へ|もっと見せ|続きを)").matcher(text).find();}
    static boolean availability(String text){return Pattern.compile("(?:co|ban).*(?:esim|e-sim|sim).*(?:khong|ko)[ ?.!]*$|(?:do you|can i).*(?:have|offer|sell|support|get)|(?:有没有|有沒有|是否).*(?:esim|套餐)|(?:esim|요금제).*(?:있나요|있어요|지원하나요)|(?:esim|プラン).*(?:ありますか|扱っていますか|対応していますか)").matcher(text).find();}
    static boolean wantsAdvice(String text){return Pattern.compile("\\b(?:need|want|looking for|mua)\\b|\\b(?:can|muon) (?:dung|tim)\\b|需要|想买|想買|필요|사고|구입|欲しい|ほしい|探しています").matcher(text).find();}
    static boolean quantityChange(String text){
        String value=ProductQuantities.normalize(text).strip();
        String quantity="[0-9]+(?:[.,][0-9]+)?\\s*(?:days?|weeks?|ngay|tuan|日(?:間)?|週間|일|주|天|周|gb|mb|vnd|usd|eur|jpy|krw)";
        return value.matches("(?:please )?(?:change|switch|instead) to "+quantity+"(?: please)?[.!。 ]*")
                ||value.matches("(?:doi|chuyen) sang "+quantity+"(?: nhe| a)?[.!。 ]*")
                ||value.matches("(?:改到|换到|換到)\\s*"+quantity+"[.!。 ]*")
                ||value.matches(quantity+"(?:に|へ)変更(?:します|してください|して)?[.!。 ]*");
    }
    static boolean yes(String text){return Pattern.compile("^(?:dung(?: roi)?|vang|da|phai|yes|yeah|correct|that.s right|好的|是的|对|對|네|예|맞아요|はい|そうです|その通り)(?:[ ,.!。].*)?$").matcher(text).matches();}
    static boolean no(String text){return text.matches("(?:khong(?: phai)?|no|nope|不对|不對|不是|아니요|아니에요|いいえ|違います)[.!。 ]*");}
    static String taiwanCandidate(String text,boolean active){
        if((active||text.matches(".*(?:di |mua |esim|du lich).*"))
                &&Pattern.compile("(?<![a-z])dai(?![a-z])").matcher(text).find()
                &&!Pattern.compile("dai loan|dai ly|dai phat|dai truyen|khong.*dai").matcher(text).find())return "TW";
        return null;
    }
    static Integer bareDays(String text){
        String value=text.replaceFirst("^(?:dung(?: roi)?|vang|da|yes|correct|是的|对|네|예|はい|そうです)[ ,.!。]+","")
                .replaceFirst("(?:です|でお願いします|お願いします|please|nhe|a)[.!。 ]*$","").strip();
        if(value.length()>35||!value.matches("[\\p{L}0-9 -]+"))return null;
        return ProductQuantities.number(value);
    }
    static boolean unclearDays(String text){
        return text.matches("-?[0-9０-９]{5,}|-[0-9０-９]+|[0-9０-９]+\\s*(?:or|hoac|to|den|[-~〜～]|到|至|或|또는|から|か)\\s*[0-9０-９]+[ ?.!。]*")
                ||text.matches("(?:chua ro|chua biet|khong chac|not sure|unsure|不知道|不确定|모르겠어요|잘 모르겠어요|未定|わかりません)[ ?.!。]*");
    }
}
