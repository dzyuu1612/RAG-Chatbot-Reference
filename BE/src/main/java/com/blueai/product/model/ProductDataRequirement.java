package com.blueai.product.model;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.GermanSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.ItalianSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.PortugueseSalesInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductQuantities;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.SpanishSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import com.blueai.rag.chat.service.ReplyLanguages;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** Explicit allocation basis prevents daily allowances from masquerading as a total bundle. */
public record ProductDataRequirement(BigDecimal minimumMb,ProductFacts.DataAllowance.Period period,boolean unlimited,Relation relation) {
    public enum Relation { MINIMUM, MAXIMUM, EXACT }
    public ProductDataRequirement(BigDecimal minimumMb,ProductFacts.DataAllowance.Period period,boolean unlimited) {
        this(minimumMb,period,unlimited,Relation.MINIMUM);
    }
    public ProductDataRequirement {
        relation=relation==null?Relation.MINIMUM:relation;
        if(period==null||period==ProductFacts.DataAllowance.Period.UNKNOWN||unlimited==(minimumMb!=null)
                ||minimumMb!=null&&(minimumMb.signum()<=0||minimumMb.precision()>30||minimumMb.compareTo(new BigDecimal("1000000000"))>0))
            throw new IllegalArgumentException("Data requirement must have a verified allocation basis and positive bounded amount or unlimited flag");
    }
    private static final Pattern AMOUNT=Pattern.compile("(?i)(?<![a-z0-9.])(\\d+(?:[.,]\\d{1,6})?)\\s*(gb|mb)(?![a-z])");
    private static final Pattern FRENCH_GO=Pattern.compile("(?<=\\d)\\s*go\\b(?!\\s*(?:to\\b|-))");
    private static final Pattern FRENCH_MO=Pattern.compile("(?<=\\d)\\s*mo\\b");
    private static final Pattern PURE_FRENCH_DATA_SLOT=Pattern.compile(
            "^(?:(?:au\\s+maximum|au\\s+plus|pas\\s+plus\\s+de|maximum|max|exactement|environ|pas\\s+besoin\\s+de|je\\s+ne\\s+veux\\s+pas)\\s+)?"
            + "\\d+(?:[.,]\\d{1,6})?\\s*(?:go|mo)(?:\\s*(?:au\\s+total|total|/\\s*jour|par\\s+jour|chaque\\s+jour|quotidien(?:ne)?))?"
            + "(?:\\s*(?:svp|s['’ ]?il\\s+vous\\s+plait|merci))?[.! ]*$");
    private static final Pattern DAILY=Pattern.compile("(?iu)/\\s*(?:day|ngay|天|日|일|dia|tag|giorno|दिन|ມື້|ថ្ងៃ|يوم)|per day|each day|daily|moi ngay|每天|每日|單日|매일|하루(?:에|당)?|일일|毎日|(?<!\\d)1日(?:(?:あたり|当たり|につき)|\\s*(?=\\d+(?:[.,]\\d+)?\\s*(?:gb|mb)))|/日|/\\s*jour\\b|par jour|chaque jour|quotidien(?:ne)?|\\b(?:al|ao|por|cada)\\s+dia\\b|\\bdiari[oa]s?\\b|\\b(?:pro|je)\\s+tag\\b|\\bt[aäe]{1,2}glich(?:e[nsr]?)?\\b|\\b(?:al|ogni|per)\\s+giorno\\b|\\bgiornalier[oaie]\\b");
    private static final Pattern UNLIMITED=Pattern.compile("(?iu)unlimited (?:data|internet)|(?:data|internet) unlimited|khong gioi han (?:data|du lieu|dung luong)|(?:data|du lieu|dung luong) khong gioi han|无限流量|無限流量|不限流量|吃到飽|無限上網|무제한\\s*(?:데이터|인터넷)|(?:데이터|인터넷)\\s*무제한|データ無制限|無制限データ|容量無制限|donnees illimitees|internet illimite|(?:datos|dados|internet)\\s+ilimitad[oa]s?|s(?:in|em)\\s+limite\\s+de\\s+(?:datos|dados|internet)|(?:unbegrenzte[ns]?|unlimitierte[ns]?)\\s+(?:daten(?:volumen)?|internet)|ohne\\s+datenlimit|(?:dati|internet|giga)\\s+illimitat[oaie]|senza\\s+limit[ei](?:\\s+di\\s+(?:dati|internet|giga))?");
    private static final Pattern REMOVE=Pattern.compile("(?iu)(?:remove|no|without)\\s+(?:the\\s+)?(?:data minimum|minimum data requirement)|(?:quitar|eliminar|sin)\\s+(?:el\\s+)?(?:limite\\s+(?:minimo\\s+)?de\\s+datos|requisito\\s+(?:minimo\\s+)?de\\s+datos)|(?:remover|tirar|sem)\\s+(?:o\\s+)?(?:limite\\s+(?:minimo\\s+)?de\\s+dados|requisito\\s+(?:minimo\\s+)?de\\s+dados)|(?:entfernen|l[oö]schen|loeschen|ohne|kein(?:e|en)?)\\s+(?:(?:das|die|den)\\s+)?(?:mindest)?daten(?:menge|limit|anforderung)?|(?:rimuov(?:ere|i)|togli(?:ere)?|elimin(?:a|are)|senza|nessun)\\s+(?:(?:il|i)\\s+)?(?:limite\\s+(?:minimo\\s+)?di\\s+dati|requisit[oi]\\s+(?:minimo\\s+)?di\\s+dati|dati\\s+minimi)|bo (?:gioi han|yeu cau) dung luong|khong yeu cau dung luong toi thieu|取消流量限制|取消流量要求|取消數據限制|不限流量要求|不用限制流量|(?:데이터|용량)(?:의)?\\s*(?:최소\\s*)?(?:제한|조건|요구)(?:은|는|을|이)?\\s*(?:없|제거|취소|빼)|データ(?:容量)?の?(?:条件|制限|指定)(?:は|を)?(?:なし|不要|解除|取り消し)|(?:убрать|убери|снять|отменить|без)\\s+(?:ограничени[яей]\\s+(?:по\\s+)?(?:трафик[ау]?|данным|интернет[ау]?|объ[её]м[ау]?)|требовани[яей]\\s+(?:к\\s+)?(?:данным|трафику))|не\\s+важно\\s+сколько\\s+(?:гб|мб|данных|трафика)|без\\s+ограничений\\s+по\\s+данным|(?:ยกเลิก|ลบ|เอาออก|ไม่จำกัด|ไม่ต้องกำหนด)\\s*(?:ขั้นต่ำ)?(?:ปริมาณ)?(?:ข้อมูล|เน็ต|ดาต้า)|ไม่จำกัดปริมาณ(?:ข้อมูล|เน็ต)|ไม่มีขั้นต่ำ(?:ข้อมูล|เน็ต)|(?:डेटा\\s*(?:की\\s*)?(?:सीमा|शर्त)\\s*(?:हटाएं|नहीं)|बगैर\\s*डेटा\\s*सीमा)|(?:ບໍ່ຈຳກັດຂໍ້ມູນຂັ້ນຕ່ຳ|ຍົກເລີກເງື່ອນໄຂຂໍ້ມູນ)|(?:មិនកំណត់បរិមាណទិន្នន័យ|លុបលក្ខខណ្ឌទិន្នន័យ)|(?:ازال[ةه]\\s*(?:شرط|حد)\\s*(?:ال)?بيانات|بدون\\s*(?:شرط|حد\\s*ادني\\s*(?:لل)?)بيانات|الغاء\\s*(?:شرط|حد)\\s*(?:ال)?بيانات)");
    public record Input(boolean mentioned,boolean remove,boolean ambiguous,ProductDataRequirement requirement) { }
    public static Input parse(String text) {
        String sanitized=text.replaceAll("(?iu)\\b(?:or[cç]amento|pre[cç]o|tempo|dura[cç][aã]o)\\s+ilimitad[oa]s?\\b|\\bilimitad[oa]s?\\s+(?:or[cç]amento|pre[cç]o|tempo)\\b|\\b(?:unbegrenzte[ns]?|unlimitierte[ns]?)\\s+(?:budget|dauer|zeit|preis)\\b|\\b(?:budget|dauer|zeit|preis)\\s+(?:unbegrenzt|unlimitiert)\\b|\\b(?:budget|prezzo|tempo|durata)\\s+illimitat[oaie]\\b|\\billimitat[oaie]\\s+(?:budget|prezzo|tempo|durata)\\b"," ");
        String value=RussianSalesInput.dataUnits(ProductQuantities.normalize(ArabicSalesInput.dataUnits(KhmerSalesInput.dataUnits(LaoSalesInput.dataUnits(HindiSalesInput.dataUnits(ThaiSalesInput.dataUnits(ItalianSalesInput.dataUnits(GermanSalesInput.dataUnits(PortugueseSalesInput.dataUnits(SpanishSalesInput.dataUnits(sanitized)))))))))));
        if(ReplyLanguages.frenchEnabled()) {
            value=FRENCH_GO.matcher(value).replaceAll(" gb");
            var frenchMo=FRENCH_MO.matcher(value);
            if(frenchMo.find()&&("fr-FR".equals(ReplyLanguagePolicy.detect(text))||PURE_FRENCH_DATA_SLOT.matcher(value.strip()).matches())) {
                value=frenchMo.replaceAll(" mb");
            }
        }
        if(REMOVE.matcher(value).find())return new Input(true,true,false,null);
        boolean unlimited=UNLIMITED.matcher(value).find();
        var amounts=AMOUNT.matcher(value);List<BigDecimal> values=new ArrayList<>();int firstStart=-1,firstEnd=-1;
        while(amounts.find()) {
            if(firstStart<0){firstStart=amounts.start();firstEnd=amounts.end();}
            BigDecimal mb=new BigDecimal(amounts.group(1).replace(',','.'));
            if(amounts.group(2).equalsIgnoreCase("GB"))mb=mb.multiply(BigDecimal.valueOf(1024));
            values.add(mb);
        }
        boolean unsupported=Pattern.compile("(?iu)\\d+\\s*tb\\b|(?:data|dung luong|datos|dados|dati|daten(?:volumen)?|internet|流量).*(?:at least|toi thieu|al menos|pelo menos|no minimo|minimo|almeno|mindestens|wenigstens|至少)|(?:데이터|용량).*(?:최소|이상)|최소.*(?:데이터|용량)").matcher(value).find();
        if(!unlimited&&values.isEmpty())return new Input(unsupported,false,unsupported,null);
        boolean negated=Pattern.compile("(?iu)(?:khong can|khong muon|khong lay|do not need|don't need|do not want|don't want|not need|no necesito|no quiero|nao preciso(?: de)?|nao quero|non\\s+(?:mi\\s+)?(?:serv(?:e|ono)|voglio|necessito\\s+di)|s(?:in|em)\\b|senza\\b|brauche\\s+kein(?:e|en)?|will\\s+kein(?:e|en)?|m[oö]chte\\s+kein(?:e|en)?|moechte\\s+kein(?:e|en)?|ohne\\b|不需要|不要|필요\\s*없|원하지|(?:pas besoin de|je ne veux pas)|не\\s+(?:нужн[оаы]?|надо|хочу|требуется)|(?<!\\p{L})без(?!\\p{L})|(?:ไม่(?:ต้อง)?เอา|ไม่ต้องการ|ไม่ต้อง(?:ใช้)?|ไม่ใช้)|(?:नहीं\\s*चाहिए|बिना|बगैर)|(?:ບໍ່ຕ້ອງການ|ບໍ່ເອົາ|ບໍ່ໃຊ້)|(?:មិនត្រូវការ|មិនយក|មិនប្រើ)|(?:لا\\s*(?:اريد|احتاج)|بدون|دون))[^.,;!?।॥។៕،؛؟]{0,25}\\d|\\d[^.,;!?।॥។៕،؛؟]{0,20}(?:필요\\s*없|원하지|не\\s+(?:нужн[оаы]?|надо)|nicht\\s+(?:n[oö]tig|noetig|gebraucht)|non\\s+(?:necessari[oaie]|richiest[oaie])|नहीं\\s*चाहिए|ບໍ່ຕ້ອງການ|មិនត្រូវការ|غير\\s*مطلوب)").matcher(value).find();
        boolean negativeNumber=Pattern.compile("(?iu)-\\s*\\d+(?:[.,]\\d+)?\\s*(?:gb|mb)|\\d+(?:[.,]\\d+)?\\s*(?:gb|mb)?\\s*(?:〜|~|[-–—]|から|または|\\bou\\b|\\bo\\b|\\boppure\\b|\\bfino\\s+a\\b|\\ba\\b|\\boder\\b|\\bbis\\b|(?<!\\p{L})или(?!\\p{L})|หรือ|ถึง|से|या|अथवा|ຫາ|ຫຼື|ຫລື|ទៅ|ដល់|ឬ|الي|او)\\s*\\d+(?:[.,]\\d+)?\\s*(?:gb|mb)").matcher(value).find();
        String before=firstStart<0?"":value.substring(0,firstStart),after=firstEnd<0?"":value.substring(firstEnd);
        String optionalData="\\s*(?:(?:total|data|tong(?: dung luong)?|du lieu|datos|dados|dati|al\\s+totale|in\\s+totale|totale|daten(?:volumen)?|gesamt|insgesamt|총|데이터|流量|данных|трафика|объ[её]ма|интернета|всего|ข้อมูล|เน็ต|ดาต้า|ทั้งหมด|कुल|डेटा|ລວມ|ຂໍ້ມູນ|ດາຕ້າ|សរុប|ទិន្នន័យ|اجمالي|بيانات|البيانات|انترنت)\\s*)?$";
        boolean maximum=Pattern.compile("(?iu)(?:at most|no more than|maximum|max\\.?|up to|toi da|khong qua|como maximo|no mas de|maximo|no maximo|sem passar de|hasta|al\\s+massimo|massimo|non\\s+pi[uù]\\s+di|fino\\s+a|h[oö]chstens|hoechstens|maximal|nicht\\s+mehr\\s+als|bis\\s+zu|不超过|不超過|最多|至多|최대|au maximum|au plus|pas plus de|не\\s+более|не\\s+больше|максимум|(?<!\\p{L})до(?!\\p{L})|ไม่เกิน|สูงสุด|อย่างมาก|เต็มที่|अधिकतम|ज\u093C्यादा\\s*से\\s*ज\u093C्यादा|ज्यादा\\s*से\\s*ज्यादा|ບໍ່ເກີນ|ສູງສຸດ|មិនលើស(?:ពី)?|អតិបរមា|بحد\\s*اقصي|حد\\s*اقصي|لا\\s*(?:يتجاوز|تتجاوز|يزيد|تزيد)\\s*عن|اقل\\s*من)"+optionalData).matcher(before).find()
                ||Pattern.compile("^\\s*(?:이하|이내|以内|以下|まで|สูงสุด|เป็นอย่างมาก|तक|से\\s*कम|ບໍ່ເກີນ|ចុះក្រោម|كحد\\s*اقصي)").matcher(after).find();
        boolean exact=Pattern.compile("(?iu)(?:exact(?:ly)?|chinh xac|dung|exactamente|exatamente|justo|esattamente|precisamente|esatt[oa]|genau|exakt|正好|恰好|刚好|剛好|정확히|딱|ちょうど|ぴったり|exactement|ровно|точно|พอดี|เป๊ะ|ตรงๆ|เท่ากับ|ठीक|बिल्कुल|सटीक|ພໍດີ|ຕົງ|ពិតប្រាកដ|بالضبط|تحديدا)"+optionalData).matcher(before).find()
                ||Pattern.compile("^\\s*(?:พอดี|เป๊ะ|ठीक|ພໍດີ|គត់|بالضبط)").matcher(after).find();
        boolean ambiguous=negated||negativeNumber||Pattern.compile("\\d+(?:[.,]\\d+)?\\s*(?:gb|mb)(?:の|は|も)?(?:データ)?(?:不要|いらない|必要ない)|(?:不要|いらない|必要ない).*\\d+\\s*(?:gb|mb)").matcher(value).find()||values.size()>1||unlimited&&!values.isEmpty()||values.stream().anyMatch(v->v.signum()<=0||v.compareTo(new BigDecimal("1000000000"))>0);
        return new Input(true,false,ambiguous,ambiguous?null:new ProductDataRequirement(unlimited?null:values.getFirst(),
                DAILY.matcher(ArabicSalesInput.dataUnits(KhmerSalesInput.dataUnits(LaoSalesInput.dataUnits(HindiSalesInput.dataUnits(RussianSalesInput.dataUnits(ThaiSalesInput.dataUnits(ItalianSalesInput.dataUnits(GermanSalesInput.dataUnits(PortugueseSalesInput.dataUnits(SpanishSalesInput.dataUnits(ProductCatalogService.normalize(text)))))))))))).find()?ProductFacts.DataAllowance.Period.DAILY:ProductFacts.DataAllowance.Period.TOTAL,unlimited,
                exact?Relation.EXACT:maximum?Relation.MAXIMUM:Relation.MINIMUM));
    }
    public boolean matches(ProductFacts fact) {
        var data=fact.data();
        if(data==null||data.period()!=period)return false;
        if(data.unlimited())return unlimited||relation==Relation.MINIMUM;
        if(unlimited||data.amount()==null)return false;
        BigDecimal mb=switch(data.unit()){case "MB"->data.amount();case "GB"->data.amount().multiply(BigDecimal.valueOf(1024));default->null;};
        if(mb==null)return false;
        int comparison=mb.compareTo(minimumMb);
        return switch(relation){case MINIMUM->comparison>=0;case MAXIMUM->comparison<=0;case EXACT->comparison==0;};
    }
}
