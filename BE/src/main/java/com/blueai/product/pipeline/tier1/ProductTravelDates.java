package com.blueai.product.pipeline.tier1;

import com.blueai.product.locale.ArabicSalesInput;
import com.blueai.product.locale.HindiSalesInput;
import com.blueai.product.locale.KhmerSalesInput;
import com.blueai.product.locale.LaoSalesInput;
import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.locale.RussianSalesInput;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/** Calendar dates are not durations. No locale, timezone or inclusive-day convention is guessed. */
public final class ProductTravelDates {
    private ProductTravelDates() { }
    private static final Pattern NUMERIC = Pattern.compile("(?<!\\d|\\d\\.)(?:(\\d{4})年(\\d{1,2})月(\\d{1,2})日|(\\d{4})-(\\d{1,2})-(\\d{1,2})|(\\d{1,2})([./])(\\d{1,2})\\8(\\d{4}))(?!(?:\\d|\\.\\d))");
    private static final Pattern ENGLISH = Pattern.compile("(?i)\\b(?:January|February|March|April|May|June|July|August|September|October|November|December) \\d{1,2},? \\d{4}\\b");
    private static final List<String> FRENCH_MONTHS = List.of(
            "janvier", "fevrier", "mars", "avril", "mai", "juin", "juillet", "aout",
            "septembre", "octobre", "novembre", "decembre");
    private static final Pattern FRENCH = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,2})(?:er)?\\h+(janvier|février|fevrier|mars|avril|mai|juin|juillet|août|aout|septembre|octobre|novembre|décembre|decembre)\\h+(\\d{4})(?!\\d)");
    private static final List<String> GERMAN_MONTHS = List.of(
            "januar", "februar", "marz", "april", "mai", "juni", "juli", "august",
            "september", "oktober", "november", "dezember");
    private static final Pattern GERMAN = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,2})\\.?\\h+(januar|j[aäe]{1,2}nner|februar|m[aäe]{1,2}rz|april|mai|juni|juli|august|september|oktober|november|dezember)\\h+(\\d{4})(?!\\d)");
    private static final List<String> ITALIAN_MONTHS = List.of(
            "gennaio", "febbraio", "marzo", "aprile", "maggio", "giugno", "luglio", "agosto",
            "settembre", "ottobre", "novembre", "dicembre");
    private static final Pattern ITALIAN = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,2})(?:[º°o])?\\h+(gennaio|febbraio|marzo|aprile|maggio|giugno|luglio|agosto|settembre|ottobre|novembre|dicembre)\\h+(\\d{4})(?!\\d)");
    private static final List<String> SPANISH_MONTHS = List.of(
            "enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto",
            "septiembre", "octubre", "noviembre", "diciembre");
    private static final Pattern SPANISH = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,2})(?:[º°o])?\\h+(?:de\\h+)?(enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|setiembre|octubre|noviembre|diciembre)(?:\\h+de)?\\h+(\\d{4})(?!\\d)");
    private static final List<String> PORTUGUESE_MONTHS = List.of(
            "janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto",
            "setembro", "outubro", "novembro", "dezembro");
    private static final Pattern PORTUGUESE = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(\\d{1,2})(?:[º°o])?\\h+(?:de\\h+)?(janeiro|fevereiro|mar[cç]o|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro)(?:\\h+de)?\\h+(\\d{4})(?!\\d)");
    private static final Pattern KOREAN = Pattern.compile("(?<!\\d)(\\d{4})\\s*년\\s*(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일(?!\\d)");
    private static final List<String> HINDI_MONTHS = List.of(
            "जनवरी", "फरवरी", "मार्च", "अप्रैल", "मई", "जून",
            "जुलाई", "अगस्त", "सितंबर", "अक्टूबर", "नवंबर", "दिसंबर");
    private static final Pattern HINDI = Pattern.compile(
            "(?<![\\p{L}\\p{M}\\d])(\\d{1,2})\\h+(जनवरी|फ\u093Cरवरी|फरवरी|मार्च|अप्रैल|मई|जून|जुलाई|अगस्त|सितंबर|सितम्बर|अक्टूबर|अक्तूबर|नवंबर|नवम्बर|दिसंबर|दिसम्बर)\\h+(\\d{4})(?!\\d)");
    private static final List<String> LAO_MONTHS = List.of(
            "ມັງກອນ", "ກຸມພາ", "ມີນາ", "ເມສາ", "ພຶດສະພາ", "ມິຖຸນາ",
            "ກໍລະກົດ", "ສິງຫາ", "ກັນຍາ", "ຕຸລາ", "ພະຈິກ", "ທັນວາ");
    private static final Pattern LAO = Pattern.compile(
            "(?<!\\d)(\\d{1,2})\\h*(?:ເດືອນ\\h*)?(ມັງກອນ|ກຸມພາ|ມີນາ|ເມສາ|ພຶດສະພາ|ມິຖຸນາ|ກໍລະກົດ|ສິງຫາ|ກັນຍາ|ຕຸລາ|ພະຈິກ|ທັນວາ)\\h*(?:ປີ\\h*|ຄ\\.\\s*ສ\\.\\h*)?(\\d{4})(?!\\d)");
    private static final List<String> KHMER_MONTHS = List.of(
            "មករា", "កុម្ភៈ", "មីនា", "មេសា", "ឧសភា", "មិថុនា",
            "កក្កដា", "សីហា", "កញ្ញា", "តុលា", "វិច្ឆិកា", "ធ្នូ");
    private static final Pattern KHMER = Pattern.compile(
            "(?<!\\d)(\\d{1,2})\\h*(?:ខែ\\h*)?(មករា|កុម្ភៈ|មីនា|មេសា|ឧសភា|មិថុនា|កក្កដា|សីហា|កញ្ញា|តុលា|វិច្ឆិកា|ធ្នូ)\\h*(?:ឆ្នាំ\\h*|គ\\.\\s*ស\\.\\h*)?(\\d{4})(?!\\d)");
    private static final Pattern NON_GREGORIAN_FALLBACK = Pattern.compile(
            "(?:ພ\\.\\s*ສ\\.|ព\\.\\s*ស\\.|वि\\.?\\s*सं\\.?|विक्रम\\s*संवत(?:्)?|शक\\s*संवत(?:्)?)");
    private static final Pattern VAGUE = Pattern.compile("年|月初|月底|月末|月中|一月|二月|三月|四月|五月|六月|七月|八月|九月|十月|十一月|十二月|\\b(?:departure|depart|return|travel dates|early|late|January|February|March|April|June|July|August|September|October|November|December|januar|janner|jaenner|februar|marz|maerz|juni|juli|oktober|dezember|abflug|abreise|hinflug|ruckflug|rueckflug|ruckreise|rueckreise|reisedaten|gennaio|febbraio|marzo|aprile|maggio|giugno|luglio|agosto|settembre|ottobre|novembre|dicembre|partenza|rientro|ritorno|date di viaggio|enero|febrero|abril|mayo|junio|julio|agosto|septiembre|setiembre|octubre|noviembre|diciembre|fechas de viaje|fecha de salida|fecha de regreso|fecha de vuelta|janeiro|fevereiro|maio|junho|julho|setembro|outubro|novembro|dezembro|datas de viagem|data de partida|data de regresso|data de volta)\\b|\\b(?:en|em|principios de|mediados de|finales de|inicio de|meio de|fim de|final de)\\s+marco\\b|\\b(?:im|anfang|mitte|ende)\\s+(?:januar|februar|marz|maerz|april|mai|juni|juli|august|september|oktober|november|dezember)\\b|\\b(?:a|ad|in|inizio|meta|fine)\\s+(?:gennaio|febbraio|marzo|aprile|maggio|giugno|luglio|agosto|settembre|ottobre|novembre|dicembre)\\b|\\bmai\\s+20\\d{2}\\b|ngay di|ngay ve|dau thang|cuoi thang|जनवरी|फ\u093Cरवरी|फरवरी|मार्च|अप्रैल|मई|जून|जुलाई|अगस्त|सितंबर|सितम्बर|अक्टूबर|अक्तूबर|नवंबर|नवम्बर|दिसंबर|दिसम्बर|प्रस्थान|वापसी|यात्रा\\s*की\\s*तारीख|ມັງກອນ|ກຸມພາ|ມີນາ|ເມສາ|ພຶດສະພາ|ມິຖຸນາ|ກໍລະກົດ|ສິງຫາ|ກັນຍາ|ຕຸລາ|ພະຈິກ|ທັນວາ|ວັນເດີນທາງ|ວັນກັບ|មករា|កុម្ភៈ|មីនា|មេសា|ឧសភា|មិថុនា|កក្កដា|សីហា|កញ្ញា|តុលា|វិច្ឆិកា|ធ្នូ|ថ្ងៃចេញដំណើរ|ថ្ងៃត្រឡប់|يناير|فبراير|مارس|ابريل|مايو|يونيو|يونيه|يوليو|يوليه|اغسطس|سبتمبر|اكتوبر|نوفمبر|ديسمبر|كانون الثاني|شباط|اذار|نيسان|ايار|حزيران|تموز|ايلول|تشرين الاول|تشرين الثاني|كانون الاول|تاريخ\\s*(?:السفر|المغادره|العوده|الرجوع)",Pattern.CASE_INSENSITIVE);
    private static final Pattern VAGUE_MAY = Pattern.compile(
            "(?i)(?<![\\p{L}\\d])(?:(?:in|for|during|early|mid|late|until|from|to|through|next|this)\\s+may(?![\\p{L}\\d])|may\\s+\\d{1,2}(?![\\p{L}\\d])|may\\s+20\\d{2}(?![\\p{L}\\d]))"
            + "|(?-i:(?<![\\p{L}\\d])May(?![\\p{L}\\d])(?!\\s+(?:I|we|you|he|she|it|they|there|not|be|have)(?![\\p{L}\\d])))");
    public record Range(LocalDate start, LocalDate end) {
        public int elapsedDays() { return Math.toIntExact(ChronoUnit.DAYS.between(start,end)); }
        public int minimumDays() { return Math.max(1,elapsedDays()); }
        public int inclusiveDays() { return elapsedDays()+1; }
    }
    public enum Endpoint { DEPARTURE, RETURN, UNSPECIFIED }
    public record Input(String durationText, Range range, boolean mentioned, boolean invalid,LocalDate single,Endpoint endpoint) { }
    private record Dated(int offset,LocalDate value) { }
    public static Input parse(String text) {
        // Relative dates need the customer's timezone and an agreed calendar date.
        // Do not let Vietnamese "từ ngày" become the numeric quantity "tư ngày".
        String original = text == null ? "" : text;
        if (HindiSalesInput.hasNonGregorianCalendar(original)
                || LaoSalesInput.hasNonGregorianCalendar(original)
                || KhmerSalesInput.hasNonGregorianCalendar(original)
                || ArabicSalesInput.hasHijriDate(original)
                || NON_GREGORIAN_FALLBACK.matcher(original).find()) {
            return new Input("", null, true, true, null, Endpoint.UNSPECIFIED);
        }
        text=RussianSalesInput.dates(java.text.Normalizer.normalize(original,java.text.Normalizer.Form.NFKC));
        if (com.blueai.rag.chat.service.ReplyLanguages.hindiEnabled()) text = HindiSalesInput.normalizeDigits(text);
        if (com.blueai.rag.chat.service.ReplyLanguages.laoEnabled()) text = LaoSalesInput.normalizeDigits(text);
        if (com.blueai.rag.chat.service.ReplyLanguages.khmerEnabled()) text = KhmerSalesInput.normalizeDigits(text);
        if (com.blueai.rag.chat.service.ReplyLanguages.arabicEnabled()) text = ArabicSalesInput.dates(ArabicSalesInput.digitsAndSeparators(text));
        String normalizedText=ProductCatalogService.normalize(text);
        if(Pattern.compile("ngay mai|ngay kia|tuan sau|cuoi tuan|\\b(?:tomorrow|tonight|next week|next weekend|this weekend)\\b|明天|后天|後天|下周|下週|周末|週末|내일|모레|다음\\s*주|이번\\s*주말|明日|明後日|来週|今週末|来月|\\b(?:demain|apres-demain|la semaine prochaine|le mois prochain)\\b|(?<!\\bguten\\s)\\bmorgen\\b|\\b(?:ubermorgen|uebermorgen|nachste woche|naechste woche|nachstes wochenende|naechstes wochenende|dieses wochenende|nachsten monat|naechsten monat|domani|dopodomani|prossima settimana|settimana prossima|prossimo weekend|questo weekend|prossimo fine settimana|questo fine settimana|prossimo mese|mese prossimo|manana|pasado manana|proxima semana|semana que viene|proximo fin de semana|este fin de semana|proximo mes|mes que viene|amanha|depois de amanha|semana que vem|mes que vem)\\b|(?<![\\p{L}\\p{M}])(?:कल|परसों|अगले\\s*(?:हफ\u093C्ते|हफ्ते|सप्ताह|महीने))(?![\\p{L}\\p{M}])|ມື້ອື່ນ|ມື້ຮື|ອາທິດໜ້າ|ອາທິດຫນ້າ|ເດືອນໜ້າ|ເດືອນຫນ້າ|ທ້າຍອາທິດ|ស្អែក|ថ្ងៃស្អែក|ខានស្អែក|សប្តាហ៍ក្រោយ|សប្ដាហ៍ក្រោយ|ខែក្រោយ|ចុងសប្តាហ៍|ចុងសប្ដាហ៍|(?<![\\p{L}\\p{M}])(?:غدا|بعد\\s+غد|الاسبوع\\s+(?:القادم|الجاي|المقبل)|الشهر\\s+(?:القادم|الجاي|المقبل)|نهايه\\s+الاسبوع|عيد\\s+(?:الفطر|الاضحي)|موسم\\s+الحج|العمره)(?![\\p{L}\\p{M}])").matcher(normalizedText).find())
            return new Input("",null,true,true,null,Endpoint.UNSPECIFIED);
        List<Dated> dates=new ArrayList<>(); boolean invalid=false;
        StringBuilder rest=new StringBuilder(text);
        var korean=KOREAN.matcher(text);
        while(korean.find()) {
            try { dates.add(new Dated(korean.start(),LocalDate.of(Integer.parseInt(korean.group(1)),Integer.parseInt(korean.group(2)),Integer.parseInt(korean.group(3))))); }
            catch(java.time.DateTimeException ex){invalid=true;}
            for(int i=korean.start();i<korean.end();i++)rest.setCharAt(i,' ');
        }
        var numeric=NUMERIC.matcher(text);
        while(numeric.find()) {
            try {
                if(numeric.group(1)!=null) dates.add(new Dated(numeric.start(),LocalDate.of(Integer.parseInt(numeric.group(1)),Integer.parseInt(numeric.group(2)),Integer.parseInt(numeric.group(3)))));
                else if(numeric.group(4)!=null) dates.add(new Dated(numeric.start(),LocalDate.of(Integer.parseInt(numeric.group(4)),Integer.parseInt(numeric.group(5)),Integer.parseInt(numeric.group(6)))));
                else {
                    int day=Integer.parseInt(numeric.group(7)),month=Integer.parseInt(numeric.group(9));
                    if(day<=12 && month<=12 && day!=month)invalid=true;
                    else dates.add(new Dated(numeric.start(),LocalDate.of(Integer.parseInt(numeric.group(10)),month,day)));
                }
            } catch(java.time.DateTimeException ex) { invalid=true; }
            for(int i=numeric.start();i<numeric.end();i++) rest.setCharAt(i,' ');
        }
        var partial=Pattern.compile("(?iu)\\d{1,2}月\\d{1,2}日|\\d{1,2}\\s*월\\s*\\d{1,2}\\s*일|(?<![\\p{L}\\d])\\d{1,2}(?:\\.|[º°o])?\\h+(?:января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря|januar|j[aäe]{1,2}nner|februar|m[aäe]{1,2}rz|april|mai|juni|juli|august|september|oktober|november|dezember|gennaio|febbraio|marzo|aprile|maggio|giugno|luglio|agosto|settembre|ottobre|novembre|dicembre)(?!\\h+\\d{4})(?![\\p{L}\\d])|(?<![\\p{L}\\d])\\d{1,2}(?:\\.|[º°o])?\\h+(?:de\\h+)?(?:enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|setiembre|octubre|noviembre|diciembre|janeiro|fevereiro|mar[cç]o|abril|maio|junho|julho|agosto|setembro|outubro|novembro|dezembro)(?!\\h+(?:de\\h+)?\\d{4})(?![\\p{L}\\d])|(?<![\\p{L}\\p{M}\\d])\\d{1,2}\\h+(?:जनवरी|फ\u093Cरवरी|फरवरी|मार्च|अप्रैल|मई|जून|जुलाई|अगस्त|सितंबर|सितम्बर|अक्टूबर|अक्तूबर|नवंबर|नवम्बर|दिसंबर|दिसम्बर)(?!\\h+\\d{4})(?![\\p{L}\\p{M}\\d])|(?<![\\p{L}\\p{M}])(?:तारीख\u093C?|दिनांक)\\h*\\d{1,2}(?![\\p{L}\\p{M}\\d])|(?<!\\d)\\d{1,2}\\h*(?:ເດືອນ\\h*)?(?:ມັງກອນ|ກຸມພາ|ມີນາ|ເມສາ|ພຶດສະພາ|ມິຖຸນາ|ກໍລະກົດ|ສິງຫາ|ກັນຍາ|ຕຸລາ|ພະຈິກ|ທັນວາ)(?!\\h*(?:ປີ\\h*|ຄ\\.\\s*ສ\\.\\h*)?\\d{4})|ວັນທີ\\h*\\d{1,2}(?!\\d)|(?<!\\d)\\d{1,2}\\h*(?:ខែ\\h*)?(?:មករា|កុម្ភៈ|មីនា|មេសា|ឧសភា|មិថុនា|កក្កដា|សីហា|កញ្ញា|តុលា|វិច្ឆិកា|ធ្នូ)(?!\\h*(?:ឆ្នាំ\\h*|គ\\.\\s*ស\\.\\h*)?\\d{4})|ថ្ងៃទី\\h*\\d{1,2}(?!\\d)|(?<![\\p{L}\\d])\\d{1,2}\\h+(?:يناير|فبراير|مارس|ابريل|مايو|يونيو|يونيه|يوليو|يوليه|اغسطس|سبتمبر|اكتوبر|نوفمبر|ديسمبر|كانون الثاني|شباط|اذار|نيسان|ايار|حزيران|تموز|اب|ايلول|تشرين الاول|تشرين الثاني|كانون الاول)(?!\\h+\\d{4})(?![\\p{L}\\d])").matcher(rest.toString());
        while(partial.find()) { invalid=true; for(int i=partial.start();i<partial.end();i++)rest.setCharAt(i,' '); }
        var english=ENGLISH.matcher(text);
        while(english.find()) {
            try { dates.add(new Dated(english.start(),LocalDate.parse(english.group().replace(",",""),new java.time.format.DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern("MMMM d uuuu").toFormatter(Locale.ENGLISH).withResolverStyle(java.time.format.ResolverStyle.STRICT)))); }
            catch(DateTimeParseException ex) { invalid=true; }
            for(int i=english.start();i<english.end();i++) rest.setCharAt(i,' ');
        }
        var french = FRENCH.matcher(text);
        while (french.find()) {
            try {
                int month = 1 + FRENCH_MONTHS.indexOf(ProductCatalogService.normalize(french.group(2)));
                dates.add(new Dated(french.start(), LocalDate.of(Integer.parseInt(french.group(3)), month,
                        Integer.parseInt(french.group(1)))));
            } catch (java.time.DateTimeException ex) {
                invalid = true;
            }
            for (int i = french.start(); i < french.end(); i++) rest.setCharAt(i, ' ');
        }
        var german = GERMAN.matcher(rest.toString());
        while (german.find()) {
            try {
                String mToken = ProductCatalogService.normalize(german.group(2));
                int month = switch (mToken) {
                    case "jaenner", "janner" -> 1;
                    case "maerz" -> 3;
                    default -> 1 + GERMAN_MONTHS.indexOf(mToken);
                };
                dates.add(new Dated(german.start(), LocalDate.of(Integer.parseInt(german.group(3)), month,
                        Integer.parseInt(german.group(1)))));
            } catch (java.time.DateTimeException ex) {
                invalid = true;
            }
            for (int i = german.start(); i < german.end(); i++) rest.setCharAt(i, ' ');
        }
        var italian = ITALIAN.matcher(rest.toString());
        while (italian.find()) {
            try {
                int month = 1 + ITALIAN_MONTHS.indexOf(ProductCatalogService.normalize(italian.group(2)));
                dates.add(new Dated(italian.start(), LocalDate.of(Integer.parseInt(italian.group(3)), month,
                        Integer.parseInt(italian.group(1)))));
            } catch (java.time.DateTimeException ex) {
                invalid = true;
            }
            for (int i = italian.start(); i < italian.end(); i++) rest.setCharAt(i, ' ');
        }
        var spanish = SPANISH.matcher(rest.toString());
        while (spanish.find()) {
            try {
                String mToken = ProductCatalogService.normalize(spanish.group(2));
                int month = "setiembre".equals(mToken) ? 9 : 1 + SPANISH_MONTHS.indexOf(mToken);
                dates.add(new Dated(spanish.start(), LocalDate.of(Integer.parseInt(spanish.group(3)), month,
                        Integer.parseInt(spanish.group(1)))));
            } catch (java.time.DateTimeException ex) {
                invalid = true;
            }
            for (int i = spanish.start(); i < spanish.end(); i++) rest.setCharAt(i, ' ');
        }
        var portuguese = PORTUGUESE.matcher(rest.toString());
        while (portuguese.find()) {
            try {
                int month = 1 + PORTUGUESE_MONTHS.indexOf(ProductCatalogService.normalize(portuguese.group(2)));
                dates.add(new Dated(portuguese.start(), LocalDate.of(Integer.parseInt(portuguese.group(3)), month,
                        Integer.parseInt(portuguese.group(1)))));
            } catch (java.time.DateTimeException ex) {
                invalid = true;
            }
            for (int i = portuguese.start(); i < portuguese.end(); i++) rest.setCharAt(i, ' ');
        }
        var hindi = HINDI.matcher(rest.toString());
        while (hindi.find()) {
            try {
                int month = switch (hindi.group(2)) {
                    case "फ\u093Cरवरी" -> 2;
                    case "सितम्बर" -> 9;
                    case "अक्तूबर" -> 10;
                    case "नवम्बर" -> 11;
                    case "दिसम्बर" -> 12;
                    default -> 1 + HINDI_MONTHS.indexOf(hindi.group(2));
                };
                dates.add(new Dated(hindi.start(), LocalDate.of(Integer.parseInt(hindi.group(3)), month,
                        Integer.parseInt(hindi.group(1)))));
            } catch (java.time.DateTimeException ex) {
                invalid = true;
            }
            for (int i = hindi.start(); i < hindi.end(); i++) rest.setCharAt(i, ' ');
        }
        var lao = LAO.matcher(rest.toString());
        while (lao.find()) {
            try {
                int month = 1 + LAO_MONTHS.indexOf(lao.group(2));
                dates.add(new Dated(lao.start(), LocalDate.of(Integer.parseInt(lao.group(3)), month,
                        Integer.parseInt(lao.group(1)))));
            } catch (java.time.DateTimeException ex) {
                invalid = true;
            }
            for (int i = lao.start(); i < lao.end(); i++) rest.setCharAt(i, ' ');
        }
        var khmer = KHMER.matcher(rest.toString());
        while (khmer.find()) {
            try {
                int month = 1 + KHMER_MONTHS.indexOf(khmer.group(2));
                dates.add(new Dated(khmer.start(), LocalDate.of(Integer.parseInt(khmer.group(3)), month,
                        Integer.parseInt(khmer.group(1)))));
            } catch (java.time.DateTimeException ex) {
                invalid = true;
            }
            for (int i = khmer.start(); i < khmer.end(); i++) rest.setCharAt(i, ' ');
        }
        if (dates.stream().anyMatch(d -> d.value().getYear() >= 2400)) {
            invalid = true;
        }
        boolean mentioned=invalid||!dates.isEmpty()||VAGUE.matcher(ProductCatalogService.normalize(text)).find()
                ||VAGUE_MAY.matcher(text).find()
                ||ArabicSalesInput.mentionsDate(original)
                ||Pattern.compile("출발|출국|귀국|귀환|돌아|여행\\s*날짜|\\d{4}\\s*년|\\d{1,2}\\s*월|월초|월말|出発|帰国|帰り|旅行日程").matcher(text).find();
        dates.sort(Comparator.comparingInt(Dated::offset));
        Range range=null;LocalDate single=null;Endpoint endpoint=Endpoint.UNSPECIFIED;
        if(dates.size()==2 && !invalid) {
            range=new Range(dates.get(0).value(),dates.get(1).value());
            if(range.elapsedDays()<0 || range.elapsedDays()>3650) { range=null; invalid=true; }
        } else if(dates.size()==1&&!invalid) {
            single=dates.getFirst().value();
            String normalized=ProductCatalogService.normalize(rest.toString());
            boolean depart=Pattern.compile("\\b(?:depart(?:ure)?|leave|leaving|start)\\b|\\b(?:je pars|depart|aller)\\b|\\b(?:abflug|abreise|hinflug)\\b|\\b(?:partenza|parto|andata)\\b|\\b(?:salida|salgo|partida|parto|ida)\\b|ngay di|khoi hanh|toi di|minh di|出发|出發|启程|啟程|출발|출국|떠나|시작|出発|วันเดินทางไป|เดินทางไป|ออกเดินทาง|เดินทางวันที่|प्रस्थान|रवाना|जाने\\s*की\\s*तारीख|ເດີນທາງໄປ|ອອກເດີນທາງ|ຂາໄປ|ວັນໄປ|ចេញដំណើរ|ថ្ងៃចេញដំណើរ|ថ្ងៃទៅ|السفر|المغادره|الذهاب|الانطلاق|اسافر|اغادر").matcher(normalized).find();
            boolean returning=Pattern.compile("\\b(?:return|returning|back|end)\\b|\\b(?:retour|je rentre|je reviens)\\b|\\b(?:ruckflug|rueckflug|ruckreise|rueckreise|zuruck|zurueck)\\b|\\b(?:ritorno|rientro|torno)\\b|\\b(?:regreso|regresso|vuelta|vuelvo|volta|volto|retorno)\\b|ngay ve|tro ve|toi ve|minh ve|返回|回国|回國|回来|回來|귀국|귀환|돌아|복귀|종료|帰国|帰り|วันเดินทางกลับ|เดินทางกลับ|วันกลับ|ขากลับ|वापसी|लौटने|आने\\s*की\\s*तारीख|ເດີນທາງກັບ|ວັນກັບ|ຂາກັບ|ກັບມາ|ត្រឡប់|ថ្ងៃត្រឡប់|មកវិញ|العوده|الرجوع|الاياب|اعود|ارجع").matcher(normalized).find();
            if(depart!=returning)endpoint=depart?Endpoint.DEPARTURE:Endpoint.RETURN;
            else invalid=true;
        } else if(!dates.isEmpty())invalid=true;
        return new Input(rest.toString(),range,mentioned,invalid,single,endpoint);
    }
}
