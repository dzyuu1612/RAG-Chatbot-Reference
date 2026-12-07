package com.blueai.product.pipeline.tier1;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.FrenchSalesInput;
import com.blueai.product.locale.GermanSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.ItalianSalesInput;
import com.blueai.product.locale.JapaneseSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.PortugueseSalesInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.SpanishSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import com.blueai.product.locale.TraditionalChineseSalesInput;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A missing currency remains a pending field; it is never guessed or converted. */
public final class ProductBudgetInput {
    private ProductBudgetInput() { }
    private static final Pattern MARKER=Pattern.compile("(?iu)\\b(?:no more than|at most|up to|within|under|below|budget|maximum|max\\.?|presupuesto|menos de|como maximo|maximo|no mas de|hasta|orcamento|no maximo|nao mais de|nao mais que|ate|abaixo de|dentro de|weniger als|unter|h[oö]chstens|hoechstens|maximal|nicht mehr als|bis(?:\\s+zu)?|im rahmen von|meno di|sotto|al massimo|massimo|non pi[uù] di|fino a|entro)\\b|khong qua|duoi|toi da|ngan sach|预算|預算|低于|低於|不超过|不超過|예산(?:은|이|을)?|최대\\s*(?:금액|가격)?|予算(?:は|が|を)?|上限(?:は|が)?|\\b(?:moins de|au maximum|pas plus de)\\b");
    private static final Pattern STRONG=Pattern.compile("(?iu)\\b(?:budget|presupuesto|orcamento)\\b|ngan sach|预算|預算|예산|予算|งบ(?:ประมาณ)?|बजट|ງົບ(?:ປະມານ)?|ថវិកា|ميزاني[ةه]");
    private static final Pattern MONEY=Pattern.compile("(?<![a-z0-9.\\-])(vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad|\\$|€|¥)?\\s*(\\d+(?:[.,]\\d+)*)(?:\\s*(k|nghin|ngan|trieu|million|만|천))?\\s*(vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad|dong|đ|dollars?)?(?![a-z0-9])");
    private static final Pattern NON_MONEY_UNIT=Pattern.compile("(?iu)^\\s*(?:gb|mb|tb|go|mo|gigabytes?|megabytes?|terabytes?|giorn[oi]|settiman[ae]|mes[ei]|or[ae]|ann[oi]|person[ae]|tariff[ae]|pacchett[oi]|pian[oi]|opzion[ei]|tage?n?|wochen?|monate?n?|stunden?|jahre?n?|personen?|leute|tarife?n?|pakete?n?|optionen?|dias?|semanas?|mes(?:es)?|horas?|anos?|personas?|pessoas?|planes?|planos?|paquetes?|pacotes?|opcoes?|gigas?|megas?|teras?|jours?|semaines?|mois|heures?|ans?|annees?|personnes?|esims?|sims?|forfaits?|days?|weeks?|วัน|สัปดาห์|เดือน|ชั่วโมง|ปี|คน|รายการ|กิกะไบต์|เมกะไบต์|ngay|tuan|nguoi|people|persons?|天|日|일|명|개|週間|人|名|枚|гб|мб|тб|дн(?:я|ей)|день|недел[яиь]|месяц(?:а|ев)?|человек|людей|сим(?:ок|ка|ки)?|пакет(?:а|ов)?|दिन(?:ों)?|हफ\u093C्त[ाे]|हफ्त[ाे]|सप्ताह|महीन[ाे]|माह|जीबी|एमबी|टीबी|लोग(?:ों)?|व्यक्ति|यात्री|ई-?सिम|सिम|ມື້|ວັນ|ອາທິດ|ສັບປະດາ|ເດືອນ|ຄົນ|ທ່ານ|ຊິມ|ກິກ.*|ເມກ.*|ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|អាទិត្យ|ខែ|នាក់|មនុស្ស|ស៊ីម|ជី.*|មេ.*|يوما?|ايام|اسبوعا?|اسابيع|شهرا?|اشهر|شهور|جيجا.*|ميجا.*|تيرا.*|شريح[ةه]|شرائح|باقة|باقات|خطط|خيار.*|اشخاص|شخص)(?![a-z\\p{IsCyrillic}])");
    private static final Pattern REMOVE=Pattern.compile("(?iu)(?:no|without|remove|drop|cancel)\\s+(?:the\\s+)?(?:budget(?:\\s+limit)?|price limit)|unlimited budget|khong gioi han ngan sach|bo (?:gioi han )?ngan sach|不限预算|不限預算|不限制预算|不限制預算|取消预算(?:限制)?|取消預算(?:限制)?|예산\\s*(?:제한)?(?:은|이|을|는)?\\s*(?:없|취소|제거|빼)|예산에\\s*제한.*없|予算(?:の)?(?:制限|上限)?(?:は|を)?(?:なし|不要|解除|取り消し|設けない)|(?:sans|pas de|aucune)\\s+limite\\s+de\\s+budget|sans\\s+budget|(?:supprimer|enlever|retirer)\\s+la\\s+limite\\s+de\\s+budget|(?:sin|quitar|eliminar|cancelar)\\s+(?:el\\s+)?(?:limite\\s+de\\s+)?presupuesto|presupuesto\\s+ilimitado|(?:sem|tirar|remover|eliminar|cancelar)\\s+(?:o\\s+)?(?:limite\\s+de\\s+)?orcamento|orcamento\\s+ilimitado|(?:kein(?:e|en)?|ohne|entfernen|streichen|l[oö]schen|loeschen)\\s+(?:(?:das|den|ein(?:en)?)\\s+)?(?:budget(?:limit)?|preislimit)|unbegrenztes\\s+budget|budget\\s+unbegrenzt|(?:senza|rimuov(?:ere|i)|togli(?:ere)?|elimin(?:a|are)|annull(?:a|are)|nessun)\\s+(?:(?:il|un)\\s+)?(?:limite\\s+di\\s+)?(?:budget|spesa)|budget\\s+illimitato|(?:без|убрать|убери|снять|отменить|удалить)\\s+(?:ограничени[яей]\\s+(?:по\\s+)?(?:бюджет[ау]?|budget)|бюджет(?:\\s+не\\s+ограничен)?|budget)|(?:бюджет|budget)\\s+не\\s+(?:ограничен|важен)|нет\\s+ограничений\\s+по\\s+бюджету|ไม่จำกัด(?:งบ(?:ประมาณ)?|\\s*budget)|ไม่มี(?:งบ|budget)\\s*จำกัด|ไม่จำกัดราคา|ยกเลิก(?:ขีดจำกัด)?(?:งบ(?:ประมาณ)?|\\s*budget)|ลบ(?:ขีดจำกัด)?(?:งบ(?:ประมาณ)?|\\s*budget)|ไม่ต้องจำกัด(?:งบ|\\s*budget)|เอาวงเงิน(?:งบ|\\s*budget)\\s*ออก|(?:बजट\\s*(?:सीमा)?\\s*(?:नहीं|हटाएं|हटा\\s*दें|रद्द\\s*करें)|बिना\\s*बजट(?:\\s*सीमा)?|कोई\\s*बजट\\s*(?:सीमा\\s*)?नहीं|बजट\\s*असीमित)|(?:ບໍ່ຈຳກັດງົບ(?:ປະມານ)?|ຍົກເລີກ(?:ຂີດຈຳກັດ)?ງົບ(?:ປະມານ)?|ບໍ່ມີຂີດຈຳກັດງົບ)|(?:មិនកំណត់ថវិកា|លុប(?:ដែនកំណត់)?ថវិកា|បោះបង់ថវិកា|គ្មានដែនកំណត់ថវិកា)|(?:بدون\\s*(?:حد\\s*(?:اقصى\\s*)?(?:لل)?ميزاني[ةه]|ميزاني[ةه])|لا\\s*(?:حد\\s*(?:لل)?ميزاني[ةه]|ميزاني[ةه]\\s*محدد[ةه])|الغاء\\s*(?:حد\\s*)?(?:ال)?ميزاني[ةه]|ازال[ةه]\\s*(?:حد\\s*)?(?:ال)?ميزاني[ةه]|ميزاني[ةه]\\s*(?:غير\\s*محدود[ةه]|مفتوح[ةه]))");
    private static final Pattern VALUE=Pattern.compile("(?iu)^(vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad|\\$|€|¥)?\\s*(\\d+(?:[.,]\\d+)*)(?:\\s*(k|nghin|ngan|trieu|million|만|천))?\\s*(vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad|dong|đ|dollars?)?(?:\\s*(?:please|nhe|a|thoi|谢谢|謝謝|이하|이내|미만|까지|으로|로|예요|이에요|입니다|찾아\\s*주세요|추천해\\s*주세요|알려\\s*주세요|부탁합니다|부탁드립니다|以内|以內|以下|まで|で|に|です|お願いします|お願い|探してください|おすすめしてください|にしてください|でお願いします|で探してください|でおすすめしてください|svp|s['’]?il\\s+vous\\s+plait|s\\s+il\\s+vous\\s+plait|merci|por\\s+favor|porfa|gracias|obrigad[oa]|no\\s+maximo|como\\s+maximo|maximum|maximo|max|bitte|danke|vielen\\s+dank|h[oö]chstens|hoechstens|maximal|per\\s+favore|per\\s+cortesia|grazie(?:\\s+mille)?|al\\s+massimo|massimo|пожалуйста|ครับ|ค่ะ|คะ|นะ|जी|कृपया|धन्यवाद|शुक्रिया|ເຈົ້າ|ໂດຍ|ນະ|ຂອບໃຈ|បាទ|ចាស|ចា៎|ណា|អរគុណ|من\\s+فضلك|لو\\s+سمحت|شكرا))*[.!।॥។៕؟。 ]*$");
    private static final Pattern CLAUSE_VALUE=Pattern.compile(VALUE.pattern().replace("[.!।॥។៕؟。 ]*$","(?=$|[;،؛؟।॥។៕，。]|,?\\s+(?:and|va|cho|for|with|und|f[uü]r|fuer|mit|e|per|con)\\b)"));
    private static final Pattern CURRENCY=Pattern.compile("(?iu)^(?:(?:currency is|currency|tien te la|tien te|货币|貨幣|幣別(?:是|為)?|통화는|통화|通貨は|通貨|devise(?:\\s+est)?|(?:la\\s+)?(?:moneda|divisa)(?:\\s+es)?|(?:a\\s+)?moeda(?:\\s+e)?|w[aä]hrung(?:\\s+ist)?|waehrung(?:\\s+ist)?|(?:la\\s+)?valuta(?:\\s+(?:[eè]))?|in|em|en|валюта|в|สกุลเงิน(?:คือ|เป็น)?|เป็นสกุลเงิน|เป็น|मुद्रा|ສະກຸນເງິນ|រូបិយប័ណ្ណ|العمل[ةه])\\s*[:：]?\\s*)?(vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad|dong)(?:으로|로|で)?(?:\\s*(?:please|nhe|a|谢谢|謝謝|예요|이에요|입니다|해\\s*주세요|お願いします|です|にしてください|svp|s['’]?il\\s+vous\\s+plait|s\\s+il\\s+vous\\s+plait|merci|por\\s+favor|porfa|gracias|obrigad[oa]|bitte|danke|vielen\\s+dank|per\\s+favore|per\\s+cortesia|grazie(?:\\s+mille)?|пожалуйста|ครับ|ค่ะ|คะ|นะ|जी|कृपया|धन्यवाद|शुक्रिया|ເຈົ້າ|ໂດຍ|ນະ|ຂອບໃຈ|បាទ|ចាស|ចា៎|ណា|អរគុណ|من\\s+فضلك|لو\\s+سمحت|شكرا))?[.!।॥។៕؟。 ]*$");
    private static String normalizeCurrency(String code) {
        if(code==null)return null;
        String lower=code.toLowerCase(Locale.ROOT);
        String folded=("dong".equals(lower)||"đ".equals(lower))?"vnd":lower;
        return folded.matches("vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad")?folded.toUpperCase(Locale.ROOT):null;
    }
    private static final String FOREIGN_CURRENCIES="usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad";
    private static final Pattern VI_TRIEU_DIGIT=Pattern.compile("(?iu)(?<![a-z0-9.])(\\d+)\\s*(?:triệu|trieu|tr)\\s*(\\d)(?!\\d)(?!\\s*(?:"+FOREIGN_CURRENCIES+"))(?:\\s*(vnd|đ|₫|dong))?(?!\\p{L})");
    private static final Pattern VI_TRIEU_HALF=Pattern.compile("(?iu)(?<![a-z0-9.])(\\d+)\\s*(?:triệu|trieu|tr)\\s*(?:rưỡi|ruoi)(?!\\p{L})(?!\\s*(?:"+FOREIGN_CURRENCIES+"))(?:\\s*(vnd|đ|₫|dong))?(?!\\p{L})");
    private static final Pattern VI_TRIEU_AMOUNT=Pattern.compile("(?iu)(?<![a-z0-9.])(\\d+(?:[.,]\\d+)?)\\s*(?:triệu|trieu|tr)(?!\\p{L})(?:\\s*(vnd|đ|₫|dong|"+FOREIGN_CURRENCIES+")(?!\\p{L}))?");
    private static String normalizeVietnameseTrieu(String text) {
        var digitMatcher=VI_TRIEU_DIGIT.matcher(text);
        StringBuilder digitOut=new StringBuilder();
        while(digitMatcher.find()) {
            boolean hasExplicitVnd=digitMatcher.group(3)!=null;
            if(!hasExplicitVnd&&NON_MONEY_UNIT.matcher(text.substring(digitMatcher.end())).find()) {
                digitMatcher.appendReplacement(digitOut,Matcher.quoteReplacement(digitMatcher.group()));
            }else {
                digitMatcher.appendReplacement(digitOut,Matcher.quoteReplacement(digitMatcher.group(1)+"."+digitMatcher.group(2)+" trieu vnd"));
            }
        }
        digitMatcher.appendTail(digitOut);
        String withHalf=VI_TRIEU_HALF.matcher(digitOut.toString()).replaceAll("$1.5 trieu vnd");
        var amountMatcher=VI_TRIEU_AMOUNT.matcher(withHalf);
        StringBuilder out=new StringBuilder();
        while(amountMatcher.find()) {
            String rawNum=amountMatcher.group(1);
            String normalizedNum=rawNum.matches("\\d+,\\d{1,2}")?rawNum.replace(',','.'):rawNum;
            String suffix=amountMatcher.group(2);
            String currency=suffix==null?"vnd":("đ".equals(suffix)||"₫".equals(suffix)||"dong".equalsIgnoreCase(suffix)?"vnd":suffix.toLowerCase(Locale.ROOT));
            amountMatcher.appendReplacement(out,Matcher.quoteReplacement(normalizedNum+" trieu "+currency));
        }
        amountMatcher.appendTail(out);
        return out.toString();
    }
    private static String currencyWords(String text) {
        String preserved=text
                .replaceAll("(?iu)(\\d(?:\\s*(?:k|nghìn|nghin|ngàn|ngan|triệu|trieu))?)\\s*[đ₫](?!\\p{L})","$1 vnd")
                .replaceAll("(?iu)^(\\s*(?:tiền\\s+tệ(?:\\s+là)?\\s*[:：]?\\s*)?)[đ₫]((?:\\s*(?:nhé|nhe|ạ|a|please))?[.!。 ]*)$","$1vnd$2");
        String value=ArabicSalesInput.money(KhmerSalesInput.money(LaoSalesInput.money(HindiSalesInput.money(
                JapaneseSalesInput.money(TraditionalChineseSalesInput.money(
                ThaiSalesInput.money(RussianSalesInput.money(ItalianSalesInput.money(GermanSalesInput.money(PortugueseSalesInput.money(FrenchSalesInput.money(SpanishSalesInput.money(preserved)))))))))))))
                .replaceAll("베트남\\s*동","vnd").replaceAll("미국\\s*달러","usd")
                .replaceAll("(\\d+(?:[.,]\\d+)*)(\\s*(?:만|천)?\\s*)원","$1$2 krw");
        value=ProductQuantities.foldRemainingNativeDigits(value);
        return normalizeVietnameseTrieu(value.replaceFirst("^원(?=[.!。 ]*$)","krw"));
    }
    public static final class State {
        public BigDecimal amount;
        public String currency;
        public boolean pending;
        public ProductCatalogService.Budget value(){return !pending&&amount!=null&&currency!=null ? new ProductCatalogService.Budget(amount,currency) : null;}
        public boolean accepts(String text) {
            text=currencyWords(text);
            if(text.contains(JapaneseSalesInput.UNCONFIRMED_MONEY)
                    ||text.contains(TraditionalChineseSalesInput.UNCONFIRMED_MONEY)
                    ||text.contains(RussianSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(ThaiSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(HindiSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(LaoSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(KhmerSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(ArabicSalesInput.UNCONFIRMED_CURRENCY))return true;
            if(amount!=null && text.matches("^(?:(?:1|一)人あたり|グループ全体|全員|合計)(?:の)?予算(?:です|でお願いします)?[。.! ]*$"))return false;
            var marker=MARKER.matcher(text);
            boolean limit=false;
            while(marker.find()) {
                String tail=text.substring(marker.end()).replaceFirst("(?iu)^\\s*(?:(?:la|is|de|di|da|es(?:\\s+de)?|e(?:\\s+de)?|è|ist|betr[aä]gt|betraegt|liegt\\s+bei|von)\\b|[:：]|[-—–](?=\\s)|は|が|を)?\\s*","");
                var money=MONEY.matcher(tail);
                if(money.lookingAt()&&!NON_MONEY_UNIT.matcher(tail.substring(money.end())).find())limit=true;
            }
            var money=MONEY.matcher(text);boolean explicitMoney=false;
            while(money.find())if((money.group(1)!=null||money.group(4)!=null)&&!NON_MONEY_UNIT.matcher(text.substring(money.end())).find())explicitMoney=true;
            return STRONG.matcher(text).find()||limit||explicitMoney||REMOVE.matcher(text).find()
                    ||(pending||amount!=null)&&CURRENCY.matcher(text.strip()).matches()
                    ||pending&&VALUE.matcher(text.strip()).matches()
                    ||amount!=null&&Pattern.compile("(?iu)^(?:increase|raise|change|tang|doi|改为|改為|提高|換成|調高|aumentar|subir|cambiar(?:lo)?|alterar|mudar|trocar|erh[oö]hen|erhoehen|anheben|[aä]ndern|aendern|wechseln|aumenta(?:re)?|alza(?:re)?|cambi(?:a|are)|modific(?:a|are))\\s*(?:it\\s*|es\\s*|lo\\s*)?(?:to|len|thanh|為|a|en|para|auf|zu|in|fino\\s+a)?\\s*\\d+(?:[.,]\\d+)*\\s*(?:k|vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad|dong)?[.!。 ]*$").matcher(text).matches();
        }
        public void apply(String text) {
            text=currencyWords(text);
            if(text.contains(JapaneseSalesInput.UNCONFIRMED_MONEY)||text.contains(TraditionalChineseSalesInput.UNCONFIRMED_MONEY)){amount=null;pending=true;return;}
            if(text.contains(RussianSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(ThaiSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(HindiSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(LaoSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(KhmerSalesInput.UNCONFIRMED_CURRENCY)
                    ||text.contains(ArabicSalesInput.UNCONFIRMED_CURRENCY)){amount=null;currency=null;pending=true;return;}
            if(REMOVE.matcher(text).find()){amount=null;currency=null;pending=false;return;}
            var currencyOnly=CURRENCY.matcher(text.strip());
            if((pending||amount!=null)&&currencyOnly.matches()){applyCurrency(normalizeCurrency(currencyOnly.group(1)));return;}
            String value=text.strip();
            var marker=MARKER.matcher(value);
            if(marker.find()) {
                String afterMarker=value.substring(marker.end()).replaceFirst("(?iu)^\\s*(?:(?:la|is|de|di|da|es(?:\\s+de)?|e(?:\\s+de)?|è|ist|betr[aä]gt|betraegt|liegt\\s+bei|von)\\b|[:：]|[-—–](?=\\s)|は|が|を)?\\s*","");
                if(!afterMarker.replaceAll("\\D","").isEmpty()||CURRENCY.matcher(afterMarker).matches())value=afterMarker;
            } else if(amount!=null)value=value.replaceFirst("(?iu)^(?:increase|raise|change|tang|doi|改为|改為|提高|換成|調高|aumentar|subir|cambiar(?:lo)?|alterar|mudar|trocar|erh[oö]hen|erhoehen|anheben|[aä]ndern|aendern|wechseln|aumenta(?:re)?|alza(?:re)?|cambi(?:a|are)|modific(?:a|are))\\s*(?:it\\s*|es\\s*|lo\\s*)?(?:to|len|thanh|為|a|en|para|auf|zu|in|fino\\s+a)?\\s*","");
            var codeOnly=CURRENCY.matcher(value);
            if(codeOnly.matches()){applyCurrency(normalizeCurrency(codeOnly.group(1)));return;}
            // Scan the money clause, never quantity/duration numbers elsewhere in the request.
            if(Pattern.compile("\\d\\s*[-~–〜]\\s*\\d|(?:^|\\s)-\\s*\\d").matcher(value).find()){amount=null;pending=true;return;}
            var scan=MONEY.matcher(value);List<int[]> candidates=new ArrayList<>();List<int[]> explicit=new ArrayList<>();
            while(scan.find())if(!NON_MONEY_UNIT.matcher(value.substring(scan.end())).find()) {
                int[] span={scan.start(),scan.end()};candidates.add(span);
                if(scan.group(1)!=null||scan.group(4)!=null)explicit.add(span);
            }
            List<int[]> choices=explicit.isEmpty()?candidates:explicit;
            if(choices.size()!=1){amount=null;pending=true;return;}
            var span=choices.getFirst();var matcher=MONEY.matcher(value.substring(span[0],span[1]));
            if(!matcher.matches()){amount=null;pending=true;return;}
            String remainder=value.substring(span[1]).strip();
            String firstClause=remainder.split("[,;،؛؟।॥។៕，、。]",2)[0].strip();
            if(!VALUE.matcher("1 vnd "+firstClause).matches()
                    &&!Pattern.compile("(?iu)^[,;،؛؟।॥។៕，、。]|^(?:and|va|cho|for|with|moi nguoi|moi sim|per person|per esim|each person|ca nhom|et|pour|avec|par|y|e|para|con|com|por|cada|por pessoa|por esim|todo o grupo|und|f[uü]r|fuer|mit|pro\\s+person|pro\\s+esim|je\\s+person|je\\s+esim|f[uü]r\\s+die\\s+ganze\\s+gruppe|fuer\\s+die\\s+ganze\\s+gruppe|f[uü]r\\s+alle|fuer\\s+alle|bitte|danke|a\\s+persona|per\\s+persona|per\\s+esim|per\\s+(?:tutto\\s+il\\s+|il\\s+)?gruppo|per\\s+tutti|per\\s+favore|per\\s+cortesia|grazie)\\b|^每(?:人|张|張)|^1인당|^(?:1人|1枚|一人|一枚|グループ|全員)|^(?<!\\p{L})(?:и|на|в|во|для|пожалуйста)(?!\\p{L})|^(?:สำหรับ|เพื่อ|ไป|ต่อคน|ต่อรายการ|ต่อซิม|ทั้งกลุ่ม|ทั้งหมด|รวม|และ|ครับ|ค่ะ|คะ|นะ)|^(?:के\\s+लिए|में|और|प्रति|प्रत्येक|हर|सब|पूरे|कृपया|जी|धन्यवाद)|^(?:ສຳລັບ|ເພື່ອ|ໄປ|ຕໍ່|ທັງ|ລວມ|ແລະ|ເຈົ້າ|ໂດຍ|ນະ|ຂອບໃຈ)|^(?:សម្រាប់|ដើម្បី|ទៅ|ក្នុងមួយ|ទាំង|សរុប|និង|បាទ|ចាស|ចា៎|ណា|អរគុណ)|^(?:لـ?|ل|في|مع|و|عن|لمده|لكل|للجميع|لكل\\s+شريحه|من\\s+فضلك|لو\\s+سمحت|شكرا)(?![\\p{L}\\p{M}])|^\\d+\\s*(?:दिन|हफ\u093C्त|हफ्त|सप्ताह|महीन|माह|लोग|व्यक्ति|सिम|जीबी|एमबी|ມື້|ວັນ|ອາທິດ|ເດືອນ|ຄົນ|ຊິມ|ថ្ងៃ|សប្តាហ៍|សប្ដាហ៍|ខែ|នាក់|ស៊ីម|يوم|ايام|اسبوع|اسابيع|شهر|اشهر|شرائح|اشخاص)").matcher(remainder).find()) {
                amount=null;pending=true;return;
            }
            String prefix=matcher.group(1),suffix=matcher.group(4);
            String code=suffix==null?prefix:suffix;
            if(code==null&&pending&&currency!=null)code=currency.toLowerCase(Locale.ROOT);
            if("dong".equals(code)||"đ".equals(code))code="vnd";
            try {
                String number=matcher.group(2);
                if(number.matches("\\d{1,3}(,\\d{3})+(\\.\\d{1,4})?"))number=number.replace(",","");
                else if(number.matches("\\d{1,2}(,\\d{2})*,\\d{3}(\\.\\d{1,4})?"))number=number.replace(",","");
                else if("kwd".equals(code)&&number.matches("\\d{1,3}\\.\\d{3}")); // KWD uses 3 decimal places
                else if(number.matches("\\d{1,3}(\\.\\d{3})+(,\\d{1,2})?"))number=number.replace(".","").replace(',','.');
                else if(number.matches("\\d+,\\d{1,2}"))number=number.replace(',','.');
                else if(number.indexOf(',')>=0)throw new NumberFormatException();
                amount=new BigDecimal(number);
                String multiplier=matcher.group(3);
                if(multiplier!=null) {
                    amount=amount.multiply(BigDecimal.valueOf(Set.of("trieu","million").contains(multiplier)?1_000_000:"만".equals(multiplier)?10000:1000));
                    if(amount.scale()>0&&amount.stripTrailingZeros().scale()<=0)amount=amount.setScale(0);
                }
                if(amount.signum()<0||amount.precision()>30)throw new NumberFormatException();
            }catch(NumberFormatException invalid){amount=null;}
            applyCurrency(prefix==null||prefix.equals(code) ? normalizeCurrency(code) : null);
        }

        private void applyCurrency(String code) {
            currency=code;
            if(amount!=null&&amount.stripTrailingZeros().scale()>0
                    &&("VND".equals(code)||"JPY".equals(code)||"KRW".equals(code)||"LAK".equals(code)||"KHR".equals(code))) {
                amount=null;
            }
            pending=amount==null||currency==null;
        }
    }
}
