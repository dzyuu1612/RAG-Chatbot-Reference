package com.blueai.product.model;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.pipeline.tier1.ProductQuantities;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.util.*;
import java.util.regex.Pattern;

/** Customer constraints only; never contains cached prices or a model-generated product. */
public record ProductSalesRequirements(Boolean topUpRequired,
        @Size(max=2) Set<@jakarta.validation.constraints.Pattern(regexp="4G|5G") String> networks,
        @Min(1) @Max(100) Integer quantity,boolean groupBudget,
        @Size(max=8) Set<Clarification> pending,
        @Size(max=8) List<@Valid TravelLeg> legs) {
    public enum Clarification { DESTINATION, ITINERARY, ALTERNATIVES, CAPABILITIES, BUDGET_SCOPE, QUANTITY }
    public record TravelLeg(@Size(max=249) Set<@jakarta.validation.constraints.Pattern(regexp="[A-Z]{2}") String> countries,@Min(1) @Max(3650) int days) {
        public TravelLeg { countries=Set.copyOf(countries); }
    }
    public ProductSalesRequirements {
        networks=networks==null?Set.of():Set.copyOf(networks);
        pending=pending==null?Set.of():Set.copyOf(pending);
        legs=legs==null?List.of():List.copyOf(legs);
        if(quantity!=null&&(quantity<1||quantity>100)||networks.stream().anyMatch(n->!Set.of("4G","5G").contains(n)))
            throw new IllegalArgumentException("Invalid customer requirements");
    }
    public static ProductSalesRequirements empty(){return new ProductSalesRequirements(null,Set.of(),null,false,Set.of(),List.of());}
    public ProductSalesRequirements pending(Clarification value,boolean enabled) {
        Set<Clarification> values=new HashSet<>(pending);if(enabled)values.add(value);else values.remove(value);
        return new ProductSalesRequirements(topUpRequired,networks,quantity,groupBudget,values,legs);
    }
    public ProductSalesRequirements withLegs(List<TravelLeg> values) {
        return new ProductSalesRequirements(topUpRequired,networks,quantity,groupBudget,pending,values).pending(Clarification.ITINERARY,true);
    }
    public boolean filtersCatalogue(){return Boolean.TRUE.equals(topUpRequired)||!networks.isEmpty();}
    public ProductSalesRequirements withoutTopUp(){return new ProductSalesRequirements(null,networks,quantity,groupBudget,pending,legs);}
    public boolean matches(ProductFacts fact) {
        var conditions=fact.conditions();
        return !filtersCatalogue() || conditions!=null
                &&(!Boolean.TRUE.equals(topUpRequired)||Boolean.TRUE.equals(conditions.topUpSupported()))
                &&conditions.supportedNetworks().containsAll(networks);
    }
    public ProductCatalogService.Budget perUnit(ProductCatalogService.Budget budget) {
        if(budget==null||!groupBudget||quantity==null)return budget;
        return new ProductCatalogService.Budget(budget.amount().divide(BigDecimal.valueOf(quantity),12,RoundingMode.DOWN),budget.currencyCode());
    }
    public static ProductSalesRequirements update(ProductSalesRequirements previous,String input,boolean hasBudget) {
        ProductSalesRequirements old=previous==null?empty():previous;
        StringBuilder foldedDigits = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (ch >= '๐' && ch <= '๙') foldedDigits.append((char) ('0' + ch - '๐'));
            else if (ch >= '०' && ch <= '९') foldedDigits.append((char) ('0' + ch - '०'));
            else if (ch >= '໐' && ch <= '໙') foldedDigits.append((char) ('0' + ch - '໐'));
            else if (ch >= '០' && ch <= '៩') foldedDigits.append((char) ('0' + ch - '០'));
            else if (ch >= '\u0660' && ch <= '\u0669') foldedDigits.append((char) ('0' + ch - '\u0660'));
            else if (ch >= '\u06F0' && ch <= '\u06F9') foldedDigits.append((char) ('0' + ch - '\u06F0'));
            else foldedDigits.append(ch);
        }
        String text=ProductQuantities.normalize(foldedDigits.toString())
                .replaceAll("(?<![\\p{L}\\d])(?:(?:2|hai|cap|doi)\\s+vo\\s+chong|(?:2|hai)\\s+(?:anh\\s+em|chi\\s+em|me\\s+con|bo\\s+con|cha\\s+con))(?![\\p{L}\\d])", "2 people")
                .replaceAll("(?<![\\p{L}\\d])(?:شخصان|شخصين|مسافران|مسافرين)(?![\\p{L}\\d])", "2 people")
                .replaceAll("(?<![\\p{L}\\d])(?:شريحتان|شريحتين|خطان|خطين)(?![\\p{L}\\d])", "2 esims");
        Boolean topup=old.topUpRequired;Set<String> networks=new HashSet<>(old.networks);
        Set<Clarification> pending=new HashSet<>(old.pending);Integer quantity=old.quantity;boolean group=old.groupBudget;
        boolean remove=Pattern.compile("bo (?:cac )?(?:dieu kien|yeu cau)|khong can.*(?:nap them|5g|4g|hotspot|sms)|remove.*(?:condition|requirement)|no.*(?:top.?up|hotspot).*requirement|(?:sin|quitar|eliminar|no\\s+necesito)\\s+(?:los\\s+)?(?:requisitos|condiciones)|sin\\s+requisitos|(?:sem|tirar|remover|eliminar|nao\\s+preciso)\\s+(?:dos\\s+|os\\s+)?(?:requisitos|condicoes)|sem\\s+requisitos|(?:keine|ohne|entfernen|loschen|streichen)\\s+(?:(?:die|alle)\\s+)?(?:anforderungen|bedingungen|kriterien)|(?:rimuov(?:ere|i)|togli(?:ere)?|elimin(?:a|are)|senza|nessun)\\s+(?:(?:i|le|gli)\\s+)?(?:requisiti|condizioni|criteri)|senza\\s+requisiti|取消.*(?:条件|條件|要求)|不用條件|不限條件|조건.*(?:없|제거|취소|제외)|条件(?:を|は)?(?:解除|取り消し|なし|不要|外)|(?:sans|aucune) exigence|supprimer.*condition|(?:убрать|убери|снять).*услови|без услови|ไม่ต้อง(?:ใช้|มี)?.*(?:เติมเงิน|เติมเน็ต|เติมข้อมูล|5g|4g|แชร์เน็ต|ฮอตสปอต|โทร|sms)|ลบเงื่อนไข|ยกเลิกเงื่อนไข|ไม่จำกัดเงื่อนไข|(?:शर्तें|शर्तों|आवश्यकताएं)\\s*(?:हटाएं|हटा\\s*दें|नहीं)|बिना\\s*(?:शर्त|रीचार्ज)|(?:ບໍ່ຕ້ອງໃຊ້|ຍົກເລີກເງື່ອນໄຂ|ລຶບເງື່ອນໄຂ|ບໍ່ຈຳກັດເງື່ອນໄຂ)|(?:មិនបាច់មានលក្ខខណ្ឌ|លុបលក្ខខណ្ឌ|បោះបង់លក្ខខណ្ឌ)|(?:الغاء\\s*(?:الشروط|المتطلبات)|بدون\\s*(?:شروط|متطلبات)|ازال[ةه]\\s*(?:الشروط|المتطلبات))").matcher(text).find();
        if(remove){topup=null;networks.clear();pending.remove(Clarification.CAPABILITIES);}
        else {
            boolean negatedTopUp=Pattern.compile("(?:追加)?チャージ(?:は|が|も)?(?:不要|いらない|必要ない)|(?:不用|不需要|不需|無需|免)(?:充值|加值|儲值)|(?:pas besoin de|sans|ne veux pas de|aucune|pas de)\\s+recharge|(?:no\\s+(?:necesito|quiero)|sin)\\s+recarga(?:s)?|(?:nao\\s+(?:preciso|quero)|sem)\\s+(?:de\\s+)?(?:recargas?|carregamentos?)|(?:keine|ohne|brauche\\s+keine|nicht\\s+notig)\\s+(?:aufladung|aufladen|nachladen)|(?:aufladung|aufladen)\\s+(?:nicht\\s+(?:notig|erforderlich)|ohne)|(?:non\\s+(?:mi\\s+)?(?:serv(?:e|ono)|voglio|necessito\\s+di)|senza)\\s+(?:la\\s+)?ricaric[ah](?:bile)?|ricarica\\s+non\\s+(?:necessaria|richiesta)|(?:не\\s+(?:нужн[оаы]?|надо)|без)\\s+пополнени[яей]|(?:ไม่ต้อง|ไม่เอา|ไม่ใช้|ไม่มี)\\s*(?:เติมเงิน|เติมเน็ต|เติมดาต้า|เติมข้อมูล)|(?:रिचार्ज|रीचार्ज|टॉप-?अप)\\s*(?:नहीं\\s*चाहिए|जरूरी\\s*नहीं|की\\s*जरूरत\\s*नहीं)|बिना\\s*(?:रिचार्ज|रीचार्ज|टॉप-?अप)|(?:ບໍ່ຕ້ອງ|ບໍ່ເອົາ|ບໍ່ໃຊ້)\\s*(?:ເຕີມເງິນ|ເຕີມເນັດ|ເຕີມຂໍ້ມູນ)|(?:មិនបាច់|មិនត្រូវការ|មិនយក)\\s*(?:បញ្ចូលទឹកប្រាក់|បញ្ចូលទិន្នន័យ|បន្ថែមទិន្នន័យ)|(?:لا\\s*(?:اريد|احتاج|يلزم)\\s*(?:اعاد[ةه]\\s*)?شحن|بدون\\s*(?:اعاد[ةه]\\s*)?شحن|لا\\s*يشترط\\s*(?:اعاد[ةه]\\s*)?الشحن)").matcher(text).find();
            if(negatedTopUp){topup=null;}
            else if(Pattern.compile("nap them|top[ -]?up|recharge|recarga(?:ble|vel|s)?|recargar|carregamento(?:s)?|auflad(?:bar|ung|en)|nachlad(?:bar|en)|ricaric(?:a|abile|abili|are)|充值|加值|儲值|续费|續費|추가\\s*충전|충전.*가능|追加チャージ|チャージ可能|リチャージ|пополн(?:ить|ение)|เติมเงิน|เติมเน็ต|เติมดาต้า|เติมข้อมูล|टॉप-?अप|रिचार्ज|रीचार्ज|ເຕີມເງິນ|ເຕີມເນັດ|ເຕີມຂໍ້ມູນ|ຕໍ່ອາຍຸ|បញ្ចូលទឹកប្រាក់|បញ្ចូលទិន្នន័យ|បន្ថែមទិន្នន័យ|បន្តសុពលភាព|اعاد[ةه]\\s*(?:ال)?شحن|تعبئ[ةه]\\s*(?:ال)?رصيد|شحن\\s*اضافي|قابل[ةه]\\s*(?:لل)?شحن").matcher(text).find())topup=true;
            for(String technology:List.of("4g","5g"))if(Pattern.compile("(?<![a-z0-9])"+technology+"(?![a-z0-9])").matcher(text).find()){
                if(Pattern.compile(technology+"(?:は|が|も)?(?:不要|いらない|必要ない)|(?:pas besoin de|sans|no\\s+(?:necesito|quiero)|nao\\s+(?:preciso|quero)(?:\\s+de)?|brauche\\s+kein|kein|ohne|nicht|non\\s+(?:mi\\s+)?serv(?:e|ono)|non\\s+voglio|senza|не\\s+(?:нужн[оаы]?|надо)|без|ไม่เอา|ไม่ต้อง|ไม่ใช้|बिना|बगैर|ບໍ່ຕ້ອງ|ບໍ່ເອົາ|មិនបាច់|មិនយក|بدون|لا\\s*(?:اريد|احتاج))\\s*"+technology+"|"+technology+"\\s*(?:नहीं\\s*चाहिए|जरूरी\\s*नहीं|ບໍ່ຕ້ອງການ|មិនត្រូវការ|غير\\s*مطلوب)").matcher(text).find())networks.remove(technology.toUpperCase(Locale.ROOT));
                else networks.add(technology.toUpperCase(Locale.ROOT));
            }
            if(Pattern.compile("hotspot|chia se (?:mang|du lieu)|phat wifi|tether|sms|nghe goi|goi thoai|phone number|voice call|throttl|fup|giam toc|(?:may|iphone).*\\block|\\blocked\\b|tuong thich|compatible|compartir\\s+(?:internet|datos|conexion)|partilha\\s+de\\s+(?:ligacao|dados|internet)|compartilhar\\s+(?:internet|dados|conexao)|punto\\s+de\\s+acceso|ponto\\s+de\\s+acesso|llamadas?\\s*(?:y|/)?\\s*sms|chamadas?\\s*(?:e|/)?\\s*sms|mensagens?\\s+sms|mensajes?\\s+sms|bloquead[oa]|desbloquead[oa]|bloqueio\\s+de\\s+operador|bloqueo\\s+de\\s+operador|compatibilidad(?:e)?|telefono\\s+compatible|telemovel\\s+compativel|celular\\s+compativel|movil\\s+compatible|limite\\s+de\\s+velocidad(?:e)?|wlan[- ]?teilen|anrufe?|telefonieren|telefonnummer|sprach(?:anrufe|telefonie)|drosselung|geschwindigkeits(?:begrenzung|limit)|(?:handy|telefon|gerat|iphone).*gesperrt|sim[- ]?lock|netlock|kompatibel|kompatibilitat|condivisione\\s+(?:connessione|dati|internet)|chiamate\\s*(?:e|/)?\\s*sms|messaggi\\s+sms|numero\\s+di\\s+telefono|chiamate\\s+vocali|blocc(?:o|ato)\\s+(?:operatore|sim|rete)|(?:telefono|dispositivo)\\s+compatibile|compatibilita|limite\\s+di\\s+velocita|riduzione\\s+(?:di\\s+)?velocita|sbloccato|热点|熱點|開熱點|分享網路|分享網絡|相容|支援機型|簡訊|語音通話|降速|電信鎖|鎖卡|短信|通话|通話|限速|锁机|鎖機|핫스팟|테더링|문자|음성|전화번호|속도\\s*제한|잠금|テザリング|ホットスポット|通話|電話番号|速度制限|simロック|端末対応|partage de connexion|partage (?:de )?donnees|point d['’ ]acces|appels?\\s*(?:et|/)?\\s*sms|verrouille|deverrouille|раздача интернета|точка доступа|звонки|смс|блокировка|совместим\\p{L}*|ฮอตสปอต|แชร์เน็ต|แชร์ไวไฟ|ปล่อยเน็ต|ปล่อยฮอตสปอต|โทร(?:ออก|เข้า)?|เบอร์โทร|ข้อความ|ลดสปีด|จำกัดความเร็ว|ล็อกเครื่อง|ล็อกซิม|รองรับ(?:เครื่อง|รุ่น|มือถือ|ไอโฟน)|हॉटस्पॉट|टेदरिंग|कॉल|एसएमएस|फ\u093Cोन\\s*नंबर|फोन\\s*नंबर|गति\\s*सीमा|स्पीड\\s*लिमिट|कंपैटिबल|संगत|लॉक|ຮອດສະປອດ|ແຊຣ໌ເນັດ|ແຊເນັດ|ໂທ|ຂໍ້ຄວາມ|ເບີໂທ|ຫຼຸດຄວາມໄວ|ຈຳກັດຄວາມໄວ|ລັອກ|ຮອງຮັບ(?:ເຄື່ອງ|ມືຖື)|ហតស្ពត|ចែករំលែកអ៊ីនធឺណិត|ហៅទូរសព្ទ|សារ|លេខទូរសព្ទ|កំណត់ល្បឿន|ចាក់សោ|គាំទ្រទូរសព្ទ|ត្រូវគ្នានឹងទូរសព្ទ|نقط[ةه]\\s*اتصال|مشارك[ةه]\\s*(?:ال)?(?:انترنت|بيانات|اتصال)|هوت\\s*سبوت|مكالمات|رسائل|رقم\\s*(?:هاتف|جوال)|تقليص\\s*السرع[ةه]|حد\\s*(?:ال)?سرع[ةه]|متوافق|يدعم\\s*هاتفي|مقفل|قفل\\s*الشبكه").matcher(text).find())pending.add(Clarification.CAPABILITIES);
        }
        var people=Pattern.compile("(?<![a-z0-9])([0-9]+)\\s*(?:nguoi|people|persons?|personnes?|personas?|pessoas?|personen?|leute|reisende|person[ae]|esims?\\b|sims?\\b|张|張|人|명|개|名|枚|человек|людей|сим(?:ок|ка|ки)?|คน|ท่าน|ซิม|लोग(?:ों)?|व्यक्ति|यात्री|ई-?सिम|सिम|ຄົນ|ທ່ານ|ຊິມ|ອີ-?ຊິມ|នាក់|មនុស្ស|ស៊ីម|អ៊ី-?ស៊ីម|شخصا?|اشخاص|مسافر(?:ين|ون)?|شريح[ةه]|شرائح|خطوط|افراد|فرد)(?!あたり|当たり|につき|ต่อ|ละ|प्रति|हर|ຕໍ່|ក្នុងមួយ|ម្នាក់|لكل|في\\s*ال)").matcher(text);
        if(people.find()) {
            int count=people.group(1).length()>3?101:Integer.parseInt(people.group(1));
            if(count<1||count>100){quantity=null;pending.add(Clarification.QUANTITY);}
            else{quantity=count;pending.remove(Clarification.QUANTITY);}
        }
        boolean perPerson=Pattern.compile("moi (?:nguoi|e?sim)|per (?:person|e?sim)|each (?:person|e?sim)|par (?:personne|e?sim|sim)|(?:por|cada)\\s+(?:persona|pessoa|e?sim)|(?:pro|je)\\s+(?:person|e?sim|sim)|\\b(?:a\\s+persona|per\\s+(?:persona|e?sim))\\b|每人|每张|每張|1인당|일인당|(?:1|一)(?:人|枚)(?:あたり|当たり|につき)|(?:за|на)\\s+(?:одного|кажд(?:ого|ую)|человека|одну\\s+e?sim)|ต่อ(?:คน|ท่าน|e-?sim|ซิม|เครื่อง|รายการ)|คนละ|ซิมละ|(?:प्रति\\s*(?:व्यक्ति|यात्री|लोग|ई-?सिम|सिम)|हर\\s*(?:व्यक्ति|सिम|ई-?सिम))|(?:ຕໍ່\\s*(?:ຄົນ|ທ່ານ|ຊິມ|ອີ-?ຊິມ|ເຄື່ອງ)|ຄົນລະ|ຊິມລະ)|(?:ក្នុងមួយ\\s*(?:នាក់|មនុស្ស|ស៊ីម|អ៊ី-?ស៊ីម)|ម្នាក់ៗ)|(?:لكل\\s*(?:شخص|فرد|مسافر|شريح[ةه]|خط)|للشخص\\s*الواحد|للشريح[ةه]\\s*الواحد[ةه])").matcher(text).find();
        if(perPerson){group=false;pending.remove(Clarification.BUDGET_SCOPE);}
        else if(Pattern.compile("ca nhom|tong ngan sach|tong cong.*vnd|(?:total|group).{0,20}budget|budget.{0,20}(?:total|group)|budget (?:du groupe|de groupe|pour le groupe|pour tous)|pour tout le groupe|presupuesto\\s+(?:total|del\\s+grupo|para\\s+(?:el\\s+grupo|todos))|para\\s+todo\\s+el\\s+grupo|orcamento\\s+(?:total|do\\s+grupo|para\\s+(?:o\\s+grupo|todos))|para\\s+todo\\s+o\\s+grupo|gesamtbudget|gruppenbudget|budget\\s+(?:fur\\s+)?(?:die\\s+(?:ganze\\s+)?gruppe|alle)|fur\\s+(?:die\\s+ganze\\s+gruppe|alle)|budget\\s+(?:totale|di\\s+gruppo|del\\s+gruppo|per\\s+(?:il\\s+gruppo|tutti))|per\\s+tutto\\s+il\\s+gruppo|总预算|總預算|전체.{0,10}예산|총\\s*예산|(?:グループ|全員|全体|合計).{0,12}予算|予算.{0,12}(?:グループ|全員|全体|合計)|(?:人|名|枚).{0,8}合計|(?:общий|групповой)\\s+бюджет|бюджет\\s+(?:на\\s+всю\\s+группу|для\\s+всей\\s+группы|на\\s+всех)|на\\s+всю\\s+группу|งบ(?:ประมาณ)?(?:รวม|ทั้งกลุ่ม|ทั้งหมด)|ทั้งกลุ่ม|รวมทุกคน|สำหรับทุกคน|(?:पूरे\\s*(?:समूह|ग्रुप|परिवार)|कुल\\s*बजट|सब\\s*(?:के\\s*लिए|मिलाकर))|(?:ງົບ(?:ປະມານ)?\\s*(?:ລວມ|ທັງໝົດ|ທັງກຸ່ມ)|ທັງກຸ່ມ|ລວມທຸກຄົນ|ສຳລັບທຸກຄົນ)|(?:ថវិកា\\s*(?:សរុប|ទាំងអស់|ក្រុម)|ក្រុមទាំងមូល|សម្រាប់ទាំងអស់គ្នា)|(?:(?:ال)?ميزاني[ةه]\\s*(?:ال)?(?:اجمالي[ةه]|كلي[ةه]|عام[ةه])|للمجموع[ةه]\\s*(?:باكملها|كامل[ةه])|للكل|للجميع|اجمالي\\s*(?:ال)?ميزاني[ةه])").matcher(text).find()){group=true;pending.remove(Clarification.BUDGET_SCOPE);}
        else if(quantity!=null&&quantity>1&&hasBudget&&people.reset().find())pending.add(Clarification.BUDGET_SCOPE);
        if(group&&quantity==null)pending.add(Clarification.QUANTITY);
        return new ProductSalesRequirements(topup,networks,quantity,group,pending,old.legs);
    }
}
