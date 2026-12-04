package com.blueai.model.product;

import jakarta.validation.constraints.*;
import java.util.regex.Pattern;
import com.blueai.service.product.FrenchSalesInput;
import com.blueai.service.product.JapaneseSalesInput;
import com.blueai.service.product.ProductQuantities;
import com.blueai.service.product.RussianSalesInput;
import com.blueai.service.product.ThaiSalesInput;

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
    public static ProductSalesFlow advice(){return new ProductSalesFlow(Mode.ADVICE,Slot.NONE,null,0,false);}
    public ProductSalesFlow mode(Mode value){return new ProductSalesFlow(value,awaiting,candidateCountry,0,false);}
    public ProductSalesFlow awaiting(Slot value){return new ProductSalesFlow(mode,value,candidateCountry,page,hasMore);}
    public ProductSalesFlow candidate(String value){return new ProductSalesFlow(mode,awaiting,value,page,hasMore);}
    public ProductSalesFlow page(int value){return new ProductSalesFlow(mode,awaiting,candidateCountry,value,false);}
    public ProductSalesFlow more(boolean value){return new ProductSalesFlow(mode,awaiting,candidateCountry,page,value);}

    public static boolean browse(String text){return Pattern.compile("xem.*(?:tat ca|toan bo|danh muc)|(?:tat ca|toan bo).*(?:goi|san pham)|(?:show|list|view).*\\ball\\b|browse.*(?:catalog|plans|packages)|(?:全部|所有).*(?:套餐|产品|產品)|(?:套餐|产品|產品).*(?:全部|所有)|(?:전체|모든).*(?:요금제|상품|목록)|(?:すべて|全て|全).*(?:プラン|商品|一覧)|(?:カタログ).*(?:見せ|表示)|\\b(?:tous les|tout le catalogue|parcourir le catalogue)\\b|(?:покажите|показать|вывести|смотреть)\\s+все\\b|(?:все|весь)\\s+(?:пакеты|тарифы|варианты|каталог)|(?:ดู|แสดง|ขอ(?:ดู)?)(?:แพ็กเกจ|แพคเกจ|แพ็คเกจ|ตัวเลือก|รายการ)?ทั้งหมด|ดูแค็ตตาล็อก").matcher(text).find();}
    public static boolean next(String text){return Pattern.compile("^(?:xem )?(?:tiep|tiep theo|trang tiep|xem them)|^(?:next(?: page)?|show more|more plans|more packages)|^(?:下一页|下一頁|更多套餐|继续|繼續)|^(?:다음|더 보기)|^(?:次のページ|次へ|もっと見せ|続きを)|^(?:page suivante|voir plus de forfaits)|^(?:следующая страница|дальше|показать ещ[её]|покажите ещ[её]|ещ[её] варианты|ещ[её] пакеты|далее)|^(?:หน้าถัดไป|หน้าต่อไป|(?:ดู|แสดง)?(?:แพ็กเกจ|แพคเกจ|แพ็คเกจ|รายการ)?(?:เพิ่มเติม|ถัดไป))").matcher(text).find();}
    public static boolean availability(String text){return Pattern.compile("(?:co|ban).*(?:esim|e-sim|sim).*(?:khong|ko)[ ?.!]*$|(?:esim|e-sim|sim|goi)\\b.{0,40}\\b(?:co(?:\\s+ban)?|con)\\s*(?:khong|ko)[ ?.!]*$|(?:do you|can i).*(?:have|offer|sell|support|get)|(?:有没有|有沒有|是否).*(?:esim|套餐)|(?:esim|요금제).*(?:있나요|있어요|지원하나요)|(?:esim|プラン).*(?:ありますか|扱っていますか|対応していますか)|\\b(?:avez-vous|avez vous|proposez-vous|proposez vous|est-ce que vous avez|est ce que vous avez)\\b.*(?:esim|forfait)").matcher(text).find();}
    public static boolean wantsAdvice(String text){return ThaiSalesInput.wantsAdvice(text)||RussianSalesInput.wantsAdvice(text)||Pattern.compile("\\b(?:need|want|looking for|mua)\\b|\\b(?:can|muon) (?:dung|tim)\\b|需要|想买|想買|필요|사고|구입|欲しい|ほしい|探しています|\\b(?:je voudrais|je souhaite|je cherche|j[\'’]ai besoin|acheter)\\b").matcher(text).find();}
    private static final Pattern DESTINATION_WORD=Pattern.compile("(?<![a-z])(?:nuoc|quoc gia|country|countries|destination|diem den|noi den)(?![a-z])|国家|國家|국가|목적지|여행지|国|行き先|渡航先|目的地");
    private static final Pattern YES=Pattern.compile("^(?:"
            +"(?:dung(?: roi)?|vang|da|phai|dong y|xac nhan|chinh xac|duoc(?: roi)?|u|yes|yeah|yep|ok|okay|sure|confirm|correct|that'?s right|oui|d['’ ]accord|tout a fait)(?=$|[ ,!?;。、，]|\\.(?!\\w))"
            +"|(?:对|對|行|네|예)(?=$|[ ,.!?;。、，])"
            +"|(?:好的|是的|可以|没问题|沒問題|确认|確認|맞아요|맞습니다|오케이|동의(?:합니다|해요)?|はい|そうです|その通り|オッケー)(?=$|[ ,.!?;。、，0-9]|です|しました|ですね|お願いします|よ)"
            +").*$");
    private static final Pattern ACKNOWLEDGEMENT=Pattern.compile("^(?:"
            +"(?:cam on(?: ban| nhieu| ad| shop)?|thank(?:s| you)(?: very much| so much)?|tot roi|on roi|tuyet|khong co gi|no problem|got it|understood|merci|merci beaucoup)(?=$|[ ,!?;。、，]|\\.(?!\\w))"
            +"|(?:谢谢|謝謝|不客气|不客氣|明白|知道了|好的|没关系|沒關係)(?=$|[ ,.!?;。、，])"
            +"|(?:감사합니다|고마워요|고맙습니다|알겠습니다|좋아요|네|예)(?=$|[ ,.!?;。、，])"
            +"|(?:ありがとう(?:ございます)?|わかりました|了解(?:です)?|承知しました)(?=$|[ ,.!?;。、，])"
            +").*$");
    public static boolean quantityChange(String text){
        String preserved=text.replaceAll("(?iu)(\\d(?:\\s*(?:k|nghìn|nghin|ngàn|ngan|triệu|trieu))?)\\s*[đ₫](?!\\p{L})","$1 vnd");
        String value=ProductQuantities.normalize(JapaneseSalesInput.money(preserved)).strip();
        if(DESTINATION_WORD.matcher(value).find())return false;
        String qty="(?:[0-9]+(?:[.,][0-9]+)*\\s*(?:days?|weeks?|months?|ngay|tuan|thang|日(?:間)?|週間|週|か月|ヶ月|カ月|月|일|주(?:일)?|달|개월|天|周|星期|(?:个|個)?月|วัน|สัปดาห์|อาทิตย์|เดือน|กิกะไบต์|เมกะไบต์|gb|mb|tb|k\\b|nghin|ngan|trieu|million|vnd|usd|eur|jpy|krw|dong|dollars?|บาท|ดอง|ดอลลาร์|ยูโร|円|ドン|ドル|원)|(?:vnd|usd|eur|gbp|cny|jpy|krw|\\$|€|¥)\\s*[0-9]+(?:[.,][0-9]+)*|unlimited\\s*(?:data|internet)|khong gioi han(?:\\s*(?:data|du lieu|dung luong|ngan sach))?|无限流量|無限流量|不限流量|무제한|無制限|เน็ตไม่อั้น|เน็ตไม่จำกัด)";
        return Pattern.compile("\\b(?:change|switch)(?:\\s+(?:it|this|that|my|the)?\\s*(?:esim|plan|package|option|duration|validity|days?|trip|budget|data))?\\s+(?:to|for)\\s+(?:a\\s+|the\\s+)?"+qty).matcher(value).find()
                ||Pattern.compile("\\b(?:doi|chuyen|sua|thay doi)(?:\\s+(?:lai|giup|cho))?(?:\\s+(?:goi|loai|muc|thoi han|so ngay|ngan sach|dung luong))?\\s*(?:sang|thanh)\\s+(?:(?:goi|loai|muc|ngan sach|dung luong)\\s+)?"+qty).matcher(value).find()
                ||Pattern.compile("(?:改|换|換)(?:到|成|为|為)\\s*"+qty).matcher(value).find()
                ||Pattern.compile(qty+"\\s*(?:に|へ)?(?:の)?変更").matcher(value).find()
                ||Pattern.compile(qty+"\\s*(?:으)?로\\s*(?:변경|바꾸|바꿔)").matcher(value).find()
                ||Pattern.compile("เปลี่ยน(?:แพ็กเกจ|แพคเกจ|แพ็คเกจ|วัน|จำนวนวัน|งบ|ข้อมูล)?เป็น\\s*"+qty).matcher(value).find();
    }
    public static boolean yes(String text){return ThaiSalesInput.yes(text)||RussianSalesInput.yes(text)||YES.matcher(text).matches();}
    public static boolean no(String text){return ThaiSalesInput.no(text)||RussianSalesInput.no(text)||text.matches("(?:khong(?: phai)?|no|nope|non|pas du tout|不对|不對|不是|아니요|아니에요|いいえ|違います)[.!。 ]*");}
    public static boolean acknowledgement(String text){return yes(text)||no(text)||ThaiSalesInput.acknowledgement(text)||RussianSalesInput.acknowledgement(text)||ACKNOWLEDGEMENT.matcher(text).matches();}
    public static String taiwanCandidate(String text,boolean active){
        if((active||text.matches(".*(?:di |mua |esim|du lich).*"))
                &&Pattern.compile("(?<![a-z])dai(?![a-z])").matcher(text).find()
                &&!Pattern.compile("dai loan|dai ly|dai phat|dai truyen|khong.*dai").matcher(text).find())return "TW";
        return null;
    }
    public static Integer bareDays(String text){
        Integer thai = ThaiSalesInput.bareDays(text);
        if (thai != null) return thai;
        String value=text.replaceFirst("^(?:dung(?: roi)?|vang|da|yes|correct|是的|对|네|예|はい|そうです|oui|d['’ ]accord|exactement|tout a fait|да|хорошо|тогда)[ ,.!。]+","")
                .replaceFirst("(?:です|でお願いします|お願いします|please|nhe|a|svp|s['’ ]?il vous plait|merci|пожалуйста)[.!。 ]*$","").strip();
        if(value.length()>35||!value.matches("[\\p{L}0-9 -]+"))return null;
        Integer parsed=ProductQuantities.number(value);
        return parsed!=null?parsed:FrenchSalesInput.number(value);
    }
    public static boolean unclearDays(String text){
        return text.matches("-?[0-9０-９]{5,}|-[0-9０-９]+|[0-9０-９]+\\s*(?:or|hoac|to|den|ou|a|[-~〜～]|到|至|或|또는|から|か|(?<!\\p{L})или(?!\\p{L})|หรือ|ถึง)\\s*[0-9０-９]+[ ?.!。]*")
                ||text.matches("(?:chua ro|chua biet|khong chac|not sure|unsure|不知道|不确定|모르겠어요|잘 모르겠어요|未定|わかりません|je ne sais pas(?: encore)?|pas sur(?:e)?|je ne suis pas sur(?:e)?|aucune idee|pas encore decide|indecis|не знаю|не уверен(?:а)?|пока не знаю|ещ[её] не решил(?:а)?|ยังไม่แน่ใจ|ไม่แน่ใจ|ไม่รู้|ยังไม่รู้|ยังไม่ได้ตัดสินใจ)[ ?.!。]*");
    }
}
