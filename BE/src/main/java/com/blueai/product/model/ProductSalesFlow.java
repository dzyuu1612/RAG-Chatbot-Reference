package com.blueai.product.model;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.FrenchSalesInput;
import com.blueai.product.locale.GermanSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.ItalianSalesInput;
import com.blueai.product.locale.JapaneseSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.locale.PortugueseSalesInput;
import com.blueai.product.pipeline.tier1.ProductCueFilter;
import com.blueai.product.pipeline.tier1.ProductQuantities;
import com.blueai.product.locale.RussianSalesInput;
import com.blueai.product.locale.SpanishSalesInput;
import com.blueai.product.locale.ThaiSalesInput;
import com.blueai.product.locale.TraditionalChineseSalesInput;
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
    public static ProductSalesFlow advice(){return new ProductSalesFlow(Mode.ADVICE,Slot.NONE,null,0,false);}
    public ProductSalesFlow mode(Mode value){return new ProductSalesFlow(value,awaiting,candidateCountry,0,false);}
    public ProductSalesFlow awaiting(Slot value){return new ProductSalesFlow(mode,value,candidateCountry,page,hasMore);}
    public ProductSalesFlow candidate(String value){return new ProductSalesFlow(mode,awaiting,value,page,hasMore);}
    public ProductSalesFlow page(int value){return new ProductSalesFlow(mode,awaiting,candidateCountry,value,false);}
    public ProductSalesFlow more(boolean value){return new ProductSalesFlow(mode,awaiting,candidateCountry,page,value);}

    public static boolean browse(String text){return Pattern.compile("(?iu)xem.*(?:tat ca|toan bo|danh muc)|(?:tat ca|toan bo).*(?:goi|san pham)|(?:show|list|view).*\\ball\\b|browse.*(?:catalog|plans|packages)|(?:全部|所有).*(?:套餐|方案|产品|產品)|(?:套餐|方案|产品|產品).*(?:全部|所有)|(?:전체|모든).*(?:요금제|상품|목록)|(?:すべて|全て|全).*(?:プラン|商品|一覧)|(?:カタログ).*(?:見せ|表示)|\\b(?:tous les|tout le catalogue|parcourir le catalogue)\\b|(?:ver|mostrar|ensena(?:r|me)|muestra(?:me)?|explorar|recorrer)\\s+(?:todos\\s+los\\s+(?:planes|paquetes)|todo\\s+el\\s+catalogo)|\\btodos\\s+los\\s+(?:planes|paquetes)\\b|(?:ver|mostrar|exibir|explorar|percorrer)\\s+(?:todos\\s+os\\s+(?:planos|pacotes)|todo\\s+o\\s+catalogo)|\\btodos\\s+os\\s+(?:planos|pacotes)\\b|(?:alle\\s+(?:tarife|pakete|angebote|optionen)|(?:den\\s+ganzen|gesamten)\\s+katalog\\s+(?:anzeigen|zeigen|durchsuchen)|katalog\\s+durchsuchen)|(?:mostr(?:a|ami)|ved(?:ere|i)|elenc(?:a|ami)|esplor(?:a|are))\\s+(?:tutt[ei]\\s+(?:i|le)\\s+(?:piani|pacchetti|tariffe|opzioni)|(?:l['’]?intero|tutto\\s+il)\\s+catalogo)|\\btutt[ei]\\s+(?:i|le)\\s+(?:piani|pacchetti|tariffe|opzioni)\\b|(?:покажите|показать|вывести|смотреть)\\s+все\\b|(?:все|весь)\\s+(?:пакеты|тарифы|варианты|каталог)|(?:ดู|แสดง|ขอ(?:ดู)?)(?:แพ็กเกจ|แพคเกจ|แพ็คเกจ|ตัวเลือก|รายการ)?ทั้งหมด|ดูแค็ตตาล็อก|(?:सभी|सारे|पूरा)\\s*(?:प्लान|पैकेज|कैटलॉग|विकल्प)\\s*(?:दिखाएं|दिखाइए|देखें|बताएं)|कैटलॉग\\s*(?:दिखाएं|दिखाइए|देखें)|(?:ເບິ່ງ|ສະແດງ|ຂໍເບິ່ງ)\\s*(?:ແພັກເກັດ|ແພັກ|ລາຍການ|ແຄັດຕາລັອກ)\\s*ທັງໝົດ|ແພັກເກັດທັງໝົດ|(?:មើល|បង្ហាញ|សុំមើល)\\s*(?:កញ្ចប់|គម្រោង|បញ្ជី|កាតាឡុក)\\s*ទាំងអស់|កញ្ចប់ទាំងអស់|(?:عرض|تصفح|ارني|اظهر)\\s*(?:جميع|كل)\\s*(?:الباقات|الخطط|الشرائح|العروض)|(?:تصفح|عرض)\\s*(?:الكتالوج|القائم[ةه]\\s*الكامل[ةه])").matcher(text).find();}
    public static boolean next(String text){return Pattern.compile("(?iu)^(?:xem )?(?:tiep|tiep theo|trang tiep|xem them)|^(?:next(?: page)?|show more|more plans|more packages)|^(?:下一页|下一頁|更多套餐|更多方案|看更多|继续|繼續)|^(?:다음|더 보기)|^(?:次のページ|次へ|もっと見せ|続きを)|^(?:page suivante|voir plus de forfaits)|^(?:p[aá]gina\\s+siguiente|siguiente\\s+p[aá]gina|siguiente|ver\\s+m[aá]s(?:\\s+(?:planes|paquetes|opciones))?|m[aá]s\\s+(?:planes|paquetes|opciones))|^(?:p[aá]gina\\s+seguinte|pr[oó]xima\\s+p[aá]gina|seguinte|ver\\s+mais(?:\\s+(?:planos|pacotes|op[cç][oõ]es))?|mais\\s+(?:planos|pacotes|op[cç][oõ]es))|^(?:n[aä]chste\\s+seite|naechste\\s+seite|mehr\\s+(?:tarife|pakete|angebote|optionen)?\\s*(?:anzeigen)?|weitere\\s+(?:tarife|pakete|angebote|optionen))|^(?:pagina\\s+successiva|prossima\\s+pagina|successiv[oa]|avanti|mostra\\s+(?:altri|di\\s+pi[uù])|vedi\\s+(?:altri|di\\s+pi[uù])|altri\\s+(?:piani|pacchetti|tariffe|opzioni))|^(?:следующая страница|дальше|показать ещ[её]|покажите ещ[её]|ещ[её] варианты|ещ[её] пакеты|далее)|^(?:หน้าถัดไป|หน้าต่อไป|(?:ดู|แสดง)?(?:แพ็กเกจ|แพคเกจ|แพ็คเกจ|รายการ)?(?:เพิ่มเติม|ถัดไป))|^(?:अगला\\s*(?:पृष्ठ|पेज)|और\\s*(?:प्लान|पैकेज|विकल्प)\\s*(?:दिखाएं|दिखाइए)|आगे\\s*दिखाएं)|^(?:ໜ້າຕໍ່ໄປ|ໜ້າຖັດໄປ|(?:ເບິ່ງ|ສະແດງ)?(?:ແພັກເກັດ|ລາຍການ)?(?:ເພີ່ມເຕີມ|ຕໍ່ໄປ))|^(?:ទំព័របន្ទាប់|(?:មើល|បង្ហាញ)?(?:កញ្ចប់|បញ្ជី)?(?:បន្ថែម|បន្ទាប់))|^(?:الصفح[ةه]\\s*(?:التالية|التاليه)|التالي|عرض\\s*المزيد(?:\\s*من\\s*(?:الباقات|الخيارات))?|المزيد\\s*من\\s*(?:الباقات|الخيارات))").matcher(text).find();}
    private static final Pattern AVAILABILITY = Pattern.compile("(?iu)(?:co|ban).*(?:esim|e-sim|sim).*(?:khong|ko)[ ?.!]*$|(?<!\\p{L})(?:esim|e-sim|sim|gói|goi)(?!\\p{L}).{0,40}\\b(?:co(?:\\s+ban)?|con)\\s*(?:khong|ko)[ ?.!]*$|(?:do you|can i).*(?:have|offer|sell|support|get)|(?:有没有|有沒有|是否).*(?:esim|套餐|方案)|(?:esim|요금제).*(?:있나요|있어요|지원하나요)|(?:esim|プラン).*(?:ありますか|扱っていますか|対応していますか)|\\b(?:avez-vous|avez vous|proposez-vous|proposez vous|est-ce que vous avez|est ce que vous avez)\\b.*(?:esim|forfait)|\\b(?:tienen|tienes|hay|ofrecen|venden|disponen\\s+de|tem|ha|oferecem|vendem|dispoem\\s+de)\\b.{0,40}\\b(?:esim|e-sim|sim|planes?|paquetes?|planos?|pacotes?)\\b|\\b(?:habt\\s+ihr|haben\\s+sie|gibt\\s+es|bieten\\s+sie\\s+an|verkaufen\\s+sie)\\b.{0,40}\\b(?:esim|e-sim|sim|tarife?n?|pakete?n?)\\b|\\b(?:avete|ha|offrite|offre|vendete|vende|ci\\s+sono|c['’]?e|disponete\\s+di)\\b.{0,40}\\b(?:esim|e-sim|sim|pian[oi]|pacchett[oi]|tariff[ae]|opzion[ei])\\b");
    public static boolean availability(String text){
        if (text == null || text.isBlank()) return false;
        String safeGoiText = ProductCueFilter.maskNonProductGoi(text);
        return HindiSalesInput.availability(text)||LaoSalesInput.availability(text)||KhmerSalesInput.availability(text)||ArabicSalesInput.availability(text)||AVAILABILITY.matcher(safeGoiText).find();
    }
    public static boolean wantsAdvice(String text){return ThaiSalesInput.wantsAdvice(text)||RussianSalesInput.wantsAdvice(text)||HindiSalesInput.wantsAdvice(text)||LaoSalesInput.wantsAdvice(text)||KhmerSalesInput.wantsAdvice(text)||ArabicSalesInput.wantsAdvice(text)||Pattern.compile("(?iu)\\b(?:need|want|looking for|mua)\\b|\\b(?:can|muon) (?:dung|tim)\\b|需要|想买|想買|想找|尋找|필요|사고|구입|欲しい|ほしい|探しています|\\b(?:je voudrais|je souhaite|je cherche|j[\'’]ai besoin|acheter|necesito|quiero|busco|estoy\\s+buscando|me\\s+gustaria|quisiera|recomiend(?:a|e|ame|eme|as)|preciso|quero|procuro|estou\\s+(?:a\\s+procurar|procurando)|gostaria|queria|recomend(?:a|e|as)|indic(?:a|e)|brauche|ben[oö]tige|benoetige|m[oö]chte|moechte|will|suche|empfehlen(?:\\s+sie)?|kaufen|ho\\s+bisogno|mi\\s+serv(?:e|ono)|vorrei|voglio|cerco|sto\\s+cercando|desidero|consigli(?:a|ami|ate)?|raccomand(?:a|i)|acquistare|comprare)\\b").matcher(text).find();}
    private static final Pattern DESTINATION_WORD=Pattern.compile("(?iu)(?<![a-z])(?:nuoc|quoc gia|country|countries|destination|diem den|noi den|pais|paises|destino|destinos|land|l[aä]nder|laender|reiseziel|reiseziele|ziel|paese|paesi|destinazione|destinazioni|meta|mete)(?![a-z])|国家|國家|국가|목적지|여행지|国|行き先|渡航先|目的地|देश|गंतव्य|प्रस्थान|वापसी|ປະເທດ|ປາຍທາງ|ប្រទេស|គោលដៅ|دول[ةه]|بلد|وجه[ةه]");
    private static final Pattern YES=Pattern.compile("^(?:"
            +"(?:dung(?: roi)?|vang|da|phai|dong y|xac nhan|chinh xac|duoc(?: roi)?|u|yes|yeah|yep|ok|okay|sure|confirm|correct|that'?s right|oui|d['’ ]accord|tout a fait|s[iíì]|sim|claro|com\\s+certeza|combinado|por\\s+supuesto|vale|de\\s+acuerdo|de\\s+acordo|correcto|correto|certo|exacto|exato|confirmo|confirmar|perfecto|perfeito|ja|genau|richtig|stimmt|einverstanden|bestatige|bestatigen|passt|alles\\s+klar|naturlich|gerne|sicher|va\\s+bene|d['’ ]accordo|esatto|corretto|confermo|confermare|perfetto|certamente|sicuro|assolutamente)(?=$|[ ,!?;。、，]|\\.(?!\\w))"
            +"|(?:对|對|行|네|예)(?=$|[ ,.!?;。、，])"
            +"|(?:好的|是的|可以|没问题|沒問題|确认|確認|맞아요|맞습니다|오케이|동의(?:합니다|해요)?|はい|そうです|その通り|オッケー)(?=$|[ ,.!?;。、，0-9]|です|しました|ですね|お願いします|よ)"
            +").*$");
    private static final Pattern ACKNOWLEDGEMENT=Pattern.compile("^(?:"
            +"(?:cam on(?: ban| nhieu| ad| shop)?|thank(?:s| you)(?: very much| so much)?|tot roi|on roi|tuyet|khong co gi|no problem|got it|understood|merci|merci beaucoup|gracias|muchas\\s+gracias|de\\s+nada|obrigad[oa]|muito\\s+obrigad[oa]|entendido|comprendido|compreendido|vale|perfecto|perfeito|de\\s+acuerdo|de\\s+acordo|genial|estupendo|otimo|danke(?:\\s+schon|\\s+sehr)?|vielen\\s+dank|verstanden|alles\\s+klar|super|perfekt|kein\\s+problem|passt|grazie(?:\\s+mille)?|prego|capito|inteso|ricevuto|va\\s+bene|d['’ ]accordo|perfetto|ottimo|nessun\\s+problema|tutto\\s+chiaro)(?=$|[ ,!?;。、，]|\\.(?!\\w))"
            +"|(?:谢谢|謝謝|不客气|不客氣|明白|知道了|好的|没关系|沒關係)(?=$|[ ,.!?;。、，])"
            +"|(?:감사합니다|고마워요|고맙습니다|알겠습니다|좋아요|네|예)(?=$|[ ,.!?;。、，])"
            +"|(?:ありがとう(?:ございます)?|わかりました|了解(?:です)?|承知しました)(?=$|[ ,.!?;。、，])"
            +").*$");
    public static boolean quantityChange(String text){
        String preserved=text.replaceAll("(?iu)(\\d(?:\\s*(?:k|nghìn|nghin|ngàn|ngan|triệu|trieu))?)\\s*[đ₫](?!\\p{L})","$1 vnd");
        String value=ProductQuantities.normalize(ArabicSalesInput.money(KhmerSalesInput.money(LaoSalesInput.money(HindiSalesInput.money(
                JapaneseSalesInput.money(TraditionalChineseSalesInput.money(ItalianSalesInput.money(GermanSalesInput.money(PortugueseSalesInput.money(SpanishSalesInput.money(preserved))))))))))).strip();
        if(DESTINATION_WORD.matcher(value).find())return false;
        String qty="(?:[0-9]+(?:[.,][0-9]+)*\\s*(?:days?|weeks?|months?|dias?|semanas?|mes(?:es)?|gigas?|megas?|euros?|dolares?|reais|real|mxn|brl|chf|franken|sfr\\.?|pfund|tage?n?|wochen?|monate?n?|gigabytes?|megabytes?|giorn[oi]|settiman[ae]|mes[ei]|tariff[ae]|pacchett[oi]|pian[oi]|opzion[ei]|franchi|franco|sterlin[ae]|dollar[io]|ngay|tuan|thang|日(?:間)?|週間|週|か月|ヶ月|カ月|月|일|주(?:일)?|달|개월|天|周|週|星期|(?:个|個)?月|วัน|สัปดาห์|อาทิตย์|เดือน|กิกะไบต์|เมกะไบต์|gb|mb|tb|k\\b|nghin|ngan|trieu|million|vnd|usd|eur|jpy|krw|twd|hkd|inr|lak|khr|sar|aed|qar|kwd|egp|mad|dong|dollars?|台幣|臺幣|港幣|บาท|ดอง|ดอลลาร์|ยูโร|円|ドン|ドル|원|जीबी|एमबी|रुपये|ກິກ|ເມກ|ກີບ|ជី|មេ|រៀល|جيجا|ميجا|ريال|درهم|دينار|جنيه)|(?:vnd|usd|eur|chf|brl|gbp|cny|jpy|krw|twd|hkd|mxn|inr|lak|khr|sar|aed|qar|kwd|egp|mad|\\$|€|¥)\\s*[0-9]+(?:[.,][0-9]+)*|unlimited\\s*(?:data|internet)|khong gioi han(?:\\s*(?:data|du lieu|dung luong|ngan sach))?|无限流量|無限流量|不限流量|吃到飽|무제한|無制限|เน็ตไม่อั้น|เน็ตไม่จำกัด|datos\\s+ilimitados|dados\\s+ilimitados|unbegrenzte[ns]?\\s+(?:daten(?:volumen)?|internet)|(?:dati|internet|giga)\\s+illimitat[oaie]|अनलिमिटेड\\s*डेटा|ເນັດບໍ່ຈຳກັດ|ទិន្នន័យគ្មានដែនកំណត់|بيانات\\s*غير\\s*محدود[ةه])";
        return Pattern.compile("\\b(?:change|switch)(?:\\s+(?:it|this|that|my|the)?\\s*(?:esim|plan|package|option|duration|validity|days?|trip|budget|data))?\\s+(?:to|for)\\s+(?:a\\s+|the\\s+)?"+qty).matcher(value).find()
                ||Pattern.compile("\\b(?:cambiar|cambia|cambie|pasar|pasa|pase|alterar|altera|altere|mudar|muda|mude|trocar|troca|troque)(?:lo|la)?(?:\\s+(?:el|la|mi|o|a|meu|minha)\\s*(?:esim|plan|plano|paquete|pacote|opcion|opcao|duracion|duracao|validez|validade|dias?|presupuesto|orcamento|datos|dados))?\\s+(?:a|por|para)\\s+(?:un\\s+|una\\s+|um\\s+|uma\\s+|el\\s+|la\\s+|o\\s+|a\\s+)?"+qty).matcher(value).find()
                ||Pattern.compile("(?iu)\\b(?:[aä]ndern|aendern|wechseln|umstellen)(?:\\s+(?:sie\\s+)?(?:es|das|den\\s+tarif|das\\s+paket|die\\s+laufzeit|die\\s+tage|das\\s+budget|das\\s+datenvolumen))?\\s+(?:auf|zu|in)\\s+"+qty).matcher(value).find()
                ||Pattern.compile("(?iu)\\b(?:auf|zu|in)\\s+"+qty+"\\s+(?:[aä]ndern|aendern|wechseln|umstellen)\\b").matcher(value).find()
                ||Pattern.compile("(?iu)\\b(?:cambi(?:a|are)|pass(?:a|are)|modific(?:a|are))(?:lo|la)?(?:\\s+(?:il|la|lo|l['’]|i|le|mio|mia)\\s*(?:esim|piano|pacchetto|tariffa|opzione|durata|validita|giorni|budget|dati))?\\s+(?:a|in|con|per)\\s+(?:un\\s+|una\\s+|il\\s+|la\\s+|lo\\s+)?"+qty).matcher(value).find()
                ||Pattern.compile("\\b(?:doi|chuyen|sua|thay doi)(?:\\s+(?:lai|giup|cho))?(?:\\s+(?:goi|loai|muc|thoi han|so ngay|ngan sach|dung luong))?\\s*(?:sang|thanh)\\s+(?:(?:goi|loai|muc|ngan sach|dung luong)\\s+)?"+qty).matcher(value).find()
                ||Pattern.compile("(?:改|换|換)(?:到|成|为|為)\\s*"+qty).matcher(value).find()
                ||Pattern.compile(qty+"\\s*(?:に|へ)?(?:の)?変更").matcher(value).find()
                ||Pattern.compile(qty+"\\s*(?:으)?로\\s*(?:변경|바꾸|바꿔)").matcher(value).find()
                ||Pattern.compile("เปลี่ยน(?:แพ็กเกจ|แพคเกจ|แพ็คเกจ|วัน|จำนวนวัน|งบ|ข้อมูล)?เป็น\\s*"+qty).matcher(value).find()
                ||Pattern.compile("(?:बदल(?:ें|कर)|कर\\s*दें)\\s*"+qty+"|"+qty+"\\s*(?:में\\s*बदल|कर\\s*दें|करें)").matcher(value).find()
                ||Pattern.compile("ປ່ຽນ(?:ແພັກເກັດ|ແພັກ|ມື້|ຈຳນວນມື້|ງົບ|ຂໍ້ມູນ)?(?:ເປັນ|ໄປເປັນ)\\s*"+qty).matcher(value).find()
                ||Pattern.compile("(?:ប្តូរ|ប្ដូរ)(?:កញ្ចប់|ថ្ងៃ|ចំនួនថ្ងៃ|ថវិកា|ទិន្នន័យ)?(?:ទៅជា|ជា)\\s*"+qty).matcher(value).find()
                ||Pattern.compile("(?:تغيير|غير|بدل|تبديل|تعديل|عدل)(?:\\s*(?:الباقه|الخطه|المده|الايام|الميزانيه|البيانات))?\\s*(?:الي|لـ?)\\s*"+qty).matcher(value).find();
    }
    public static boolean yes(String text){return ThaiSalesInput.yes(text)||RussianSalesInput.yes(text)||HindiSalesInput.yes(text)||LaoSalesInput.yes(text)||KhmerSalesInput.yes(text)||ArabicSalesInput.yes(text)||YES.matcher(text).matches();}
    public static boolean no(String text){return ThaiSalesInput.no(text)||RussianSalesInput.no(text)||HindiSalesInput.no(text)||LaoSalesInput.no(text)||KhmerSalesInput.no(text)||ArabicSalesInput.no(text)||text.matches("(?:khong(?: phai)?|no|nope|non|nao|pas du tout|para nada|de forma alguma|incorrecto|incorreto|no es correcto|nao esta correto|errado|nein|nicht|falsch|stimmt\\s+nicht|auf\\s+keinen\\s+fall|niente\\s+affatto|per\\s+niente|sbagliato|non\\s+(?:e|è)\\s+(?:corretto|giusto|vero)|errato|assolutamente\\s+no|不对|不對|不是|아니요|아니에요|いいえ|違います)[.!。 ]*");}
    public static boolean acknowledgement(String text){return yes(text)||no(text)||ThaiSalesInput.acknowledgement(text)||RussianSalesInput.acknowledgement(text)||HindiSalesInput.acknowledgement(text)||LaoSalesInput.acknowledgement(text)||KhmerSalesInput.acknowledgement(text)||ArabicSalesInput.acknowledgement(text)||ACKNOWLEDGEMENT.matcher(text).matches();}
    public static String taiwanCandidate(String text,boolean active){
        if((active||text.matches(".*(?:di |mua |esim|du lich).*"))
                &&Pattern.compile("(?<![a-z])dai(?![a-z])").matcher(text).find()
                &&!Pattern.compile("dai loan|dai ly|dai phat|dai truyen|khong.*dai").matcher(text).find())return "TW";
        return null;
    }
    public static Integer bareDays(String text){
        Integer thai = ThaiSalesInput.bareDays(text);
        if (thai != null) return thai;
        Integer hindi = HindiSalesInput.bareDays(text);
        if (hindi != null) return hindi;
        Integer lao = LaoSalesInput.bareDays(text);
        if (lao != null) return lao;
        Integer khmer = KhmerSalesInput.bareDays(text);
        if (khmer != null) return khmer;
        Integer arabic = ArabicSalesInput.bareDays(text);
        if (arabic != null) return arabic;
        String value=text.replaceFirst("^(?:dung(?: roi)?|vang|da|yes|correct|是的|对|對|네|예|はい|そうです|oui|d['’ ]accord|exactement|tout a fait|s[iíì]|sim|claro|vale|de acuerdo|de acordo|correcto|correto|certo|exacto|exato|ja|genau|richtig|einverstanden|va\\s+bene|d['’ ]accordo|esatto|corretto|да|хорошо|тогда)[ ,.!。，、]+","")
                .replaceFirst("(?:です|でお願いします|お願いします|please|nhe|a|svp|s['’ ]?il vous plait|merci|por\\s+favor|porfa|gracias|obrigad[oa]|bitte|danke|vielen\\s+dank|per\\s+favore|per\\s+cortesia|grazie(?:\\s+mille)?|пожалуйста)[.!。 ]*$","").strip();
        if(value.length()>35||!value.matches("[\\p{L}0-9 -]+"))return null;
        Integer parsed=ProductQuantities.number(value);
        if(parsed==null)parsed=FrenchSalesInput.number(value);
        if(parsed==null)parsed=SpanishSalesInput.number(value);
        if(parsed==null)parsed=PortugueseSalesInput.number(value);
        if(parsed==null)parsed=GermanSalesInput.number(value);
        return parsed!=null?parsed:ItalianSalesInput.number(value);
    }
    public static boolean unclearDays(String text){
        String digitsFolded = ProductQuantities.foldRemainingNativeDigits(text);
        return digitsFolded.matches("-?[0-9０-９]{5,}|-[0-9０-９]+|[0-9０-９]+\\s*(?:or|hoac|to|den|ou|o|oppure|fino\\s+a|a|oder|bis|[-~〜～]|到|至|或|또는|から|か|(?<!\\p{L})или(?!\\p{L})|หรือ|ถึง|से|या|अथवा|ຫາ|ຫຼື|ຫລື|ទៅ|ដល់|ឬ|الي|او)\\s*[0-9０-９]+[ ?.!।॥។៕؟。]*")
                ||text.matches("(?:chua ro|chua biet|khong chac|not sure|unsure|不知道|不确定|不確定|還不確定|還沒決定|모르겠어요|잘 모르겠어요|未定|わかりません|je ne sais pas(?: encore)?|pas sur(?:e)?|je ne suis pas sur(?:e)?|aucune idee|pas encore decide|indecis|no\\s+(?:lo\\s+)?se|no\\s+estoy\\s+segur[oa]|no\\s+se\\s+todavia|aun\\s+no\\s+(?:lo\\s+)?se|todavia\\s+no\\s+he\\s+decidido|indecis[oa]|n[aã]o\\s+(?:sei|tenho\\s+(?:a\\s+)?certeza)|ainda\\s+n[aã]o\\s+(?:sei|decidi)|wei(?:ss|ß)\\s+(?:ich\\s+)?nicht|noch\\s+nicht\\s+sicher|bin\\s+(?:mir\\s+)?(?:noch\\s+)?nicht\\s+sicher|noch\\s+unentschieden|noch\\s+unklar|unentschieden|non\\s+(?:lo\\s+)?so(?:\\s+ancora)?|non\\s+sono(?:\\s+ancora)?\\s+sicur[oa]|non\\s+ho\\s+ancora\\s+deciso|ancora\\s+da\\s+decidere|не знаю|не уверен(?:а)?|пока не знаю|ещ[её] не решил(?:а)?|ยังไม่แน่ใจ|ไม่แน่ใจ|ไม่รู้|ยังไม่รู้|ยังไม่ได้ตัดสินใจ|पता\\s*नहीं|तय\\s*नहीं|अभी\\s*(?:पता|तय)\\s*नहीं|निश्चित\\s*नहीं|ບໍ່ແນ່ໃຈ|ຍັງບໍ່ແນ່ໃຈ|ບໍ່ຮູ້|ຍັງບໍ່ຮູ້|ຍັງບໍ່ໄດ້ຕັດສິນໃຈ|មិនប្រាកដ|មិនទាន់ប្រាកដ|មិនដឹង|មិនទាន់ដឹង|មិនទាន់សម្រេចចិត្ត|لا\\s*اعرف|لست\\s*متاكد[ةه]?|غير\\s*متاكد|لم\\s*احدد\\s*بعد|غير\\s*محدد)[ ?.!।॥។៕؟。]*");
    }
}
